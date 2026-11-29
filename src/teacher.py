#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""1GB Local LLM Teacher interface (Ollama qwen2.5:1.5b) + Deterministic MockTeacher.

When the lightweight Student model abstains on an utterance, it consults the Teacher:
  - Decide whether the utterance belongs to an existing intent or needs a NEW intent.
  - Provide a concise Korean description for the intent.
  - Synthesize 6~10 diverse Korean paraphrases so the Student immediately generalizes
    without merely memorizing a single sentence.
"""

from __future__ import annotations

import json
import re
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple


@dataclass
class TeacherResponse:
    action: str                      # "existing" | "new"
    label: str                       # UPPER_SNAKE_CASE label
    description: str                 # Short Korean description
    reason: str                      # Why the teacher decided this
    synthetic_examples: List[str]    # Diverse Korean paraphrases for student distillation
    latency_ms: float
    model_name: str
    raw_text: str = ""


def _sanitize_label(raw: str, existing_labels: List[str]) -> str:
    clean = re.sub(r"[^A-Za-z0-9_]+", "_", raw.strip().upper()).strip("_")
    if not clean:
        return "CUSTOM_INTENT"
    # Normalize exact match ignoring case/underscores
    norm_map = {lbl.replace("_", "").upper(): lbl for lbl in existing_labels}
    if clean.replace("_", "") in norm_map:
        return norm_map[clean.replace("_", "")]
    return clean[:28]


def _extract_json_object(text: str) -> dict:
    text = text.strip()
    # Strip markdown code fences if present
    text = re.sub(r"^```(?:json)?\s*", "", text)
    text = re.sub(r"\s*```$", "", text)
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        m = re.search(r"\{.*\}", text, flags=re.DOTALL)
        if m:
            return json.loads(m.group(0))
        raise


class BaseTeacher:
    name: str = "base"

    def health_check(self) -> Tuple[bool, str]:
        return True, "ok"

    def consult(
        self,
        utterance: str,
        known_intents: Dict[str, str],
        student_top3: Optional[List[Tuple[str, float]]] = None,
    ) -> TeacherResponse:
        raise NotImplementedError


class OllamaTeacher(BaseTeacher):
    """Consults a local ~1GB Ollama model (default: qwen2.5:1.5b)."""

    def __init__(
        self,
        model: str = "qwen2.5:1.5b",
        base_url: str = "http://127.0.0.1:11434",
        timeout: int = 90,
    ) -> None:
        self.model = model
        self.name = f"ollama:{model}"
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self._opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def list_models(self) -> List[dict]:
        req = urllib.request.Request(f"{self.base_url}/api/tags", method="GET")
        with self._opener.open(req, timeout=5) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        return data.get("models", [])

    def health_check(self) -> Tuple[bool, str]:
        try:
            models = self.list_models()
            names = [m.get("name", "") for m in models]
            if any(self.model in n or n.startswith(self.model) for n in names):
                return True, f"Ollama online ({self.model} ready)"
            return False, f"Ollama online, but '{self.model}' not pulled. Installed: {names}"
        except Exception as exc:
            return False, f"Ollama unreachable at {self.base_url}: {exc}"

    def _build_prompt(
        self,
        utterance: str,
        known_intents: Dict[str, str],
        student_top3: Optional[List[Tuple[str, float]]] = None,
    ) -> Tuple[str, str]:
        intent_lines = "\n".join(
            f"- {k}: {v}" for k, v in known_intents.items()
        )
        guess_str = ""
        if student_top3:
            guess_str = ", ".join(f"{l}({p*100:.0f}%)" for l, p in student_top3)

        system = (
            "너는 온디바이스 한국어 의도 분류기(Student)를 가르치는 교사 모델(Teacher)이다.\n"
            "반드시 JSON 객체 하나만 출력하라.\n"
            "규칙:\n"
            "1) 발화가 기존 의도의 의미와 정확히 일치할 때만 action='existing'으로 기존 label을 선택하라.\n"
            "2) 기존 의도에 없는 새로운 기능(예: 날씨, 음악, 알람, 길찾기, 번역, 조명/가전, 문자전송, 뉴스, 계산, 사진촬영, 볼륨/밝기, 쇼핑/주문, 버스/택시, 건강/운동)이면 억지로 기존 의도에 끼워 맞추지 말고 반드시 action='new'와 적절한 영문 대문자 라벨을 만들어라.\n"
            "3) synthetic_examples에는 반드시 이 의도를 잘 나타내는 자연스러운 한국어 명령 문장을 정확히 8개 작성하라(핵심 키워드 변형, 반말/존댓말 포함).\n"
            '출력 예시: {"action":"new","label":"WEATHER","description":"날씨와 기온 확인","reason":"기존 의도에 날씨 기능이 없음","synthetic_examples":["오늘 날씨 알려줘","서울 기온 몇 도야","내일 비 올까","주말 날씨 어때","미세먼지 농도 확인해줘","밖에 추운지 알려줘","오후에 소나기 오나","부산 오늘 날씨 봐줘"]}'
        )

        user = (
            f"[현재 알고 있는 의도 목록]\n{intent_lines}\n\n"
            f"[Student 보류 발화]\n\"{utterance}\"\n"
            + (f"[Student 참고 후보] {guess_str}\n" if guess_str else "")
            + "\n위 발화의 의도를 판단하고 JSON으로 답하라."
        )
        return system, user

    def consult(
        self,
        utterance: str,
        known_intents: Dict[str, str],
        student_top3: Optional[List[Tuple[str, float]]] = None,
    ) -> TeacherResponse:
        system, user = self._build_prompt(utterance, known_intents, student_top3)
        payload = json.dumps({
            "model": self.model,
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": user},
            ],
            "format": "json",
            "stream": False,
            "options": {
                "temperature": 0.2,
                "num_predict": 380,
            },
        }).encode("utf-8")

        t0 = time.perf_counter()
        req = urllib.request.Request(
            f"{self.base_url}/api/chat",
            data=payload,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with self._opener.open(req, timeout=self.timeout) as resp:
            body = json.loads(resp.read().decode("utf-8"))
        latency_ms = (time.perf_counter() - t0) * 1000.0

        raw_text = body.get("message", {}).get("content", "").strip()
        existing_labels = list(known_intents.keys())

        try:
            obj = _extract_json_object(raw_text)
        except Exception:
            # Safe fallback if small model produced malformed JSON
            obj = {
                "action": "new",
                "label": "CUSTOM_INTENT",
                "description": "사용자 새 의도",
                "reason": "JSON 파싱 폴백",
                "synthetic_examples": [utterance],
            }

        label = _sanitize_label(str(obj.get("label", "CUSTOM_INTENT")), existing_labels)
        action = "existing" if label in existing_labels else "new"
        desc = str(obj.get("description", "")).strip() or f"{label} 의도"
        reason = str(obj.get("reason", "")).strip() or "교사 모델 판단"

        examples_raw = obj.get("synthetic_examples", [])
        examples: List[str] = []
        if isinstance(examples_raw, list):
            for item in examples_raw:
                s = str(item).strip()
                if s and len(s) <= 80 and s not in examples:
                    examples.append(s)
        if not examples:
            examples = [utterance]

        return TeacherResponse(
            action=action,
            label=label,
            description=desc,
            reason=reason,
            synthetic_examples=examples[:10],
            latency_ms=latency_ms,
            model_name=self.name,
            raw_text=raw_text,
        )


class MockTeacher(BaseTeacher):
    """Deterministic local teacher for offline unit tests and reproducible capacity benchmarks."""

    def __init__(self, knowledge_bank: Dict[str, dict]) -> None:
        self.name = "mock:oracle-1gb-sim"
        self.knowledge_bank = knowledge_bank

    def consult(
        self,
        utterance: str,
        known_intents: Dict[str, str],
        student_top3: Optional[List[Tuple[str, float]]] = None,
    ) -> TeacherResponse:
        t0 = time.perf_counter()
        best_label = None
        best_score = -1

        for label, info in self.knowledge_bank.items():
            # Exact match in stream or synthetic examples
            if utterance in info.get("stream", []) or utterance in info.get("synthetic", []) or utterance in info.get("test", []):
                best_label = label
                break
            # Keyword overlap fallback
            kws = info.get("keywords", [])
            hits = sum(1 for kw in kws if kw in utterance)
            if hits > best_score and hits > 0:
                best_score = hits
                best_label = label

        if best_label is None:
            best_label = student_top3[0][0] if student_top3 else "UNKNOWN"
            info = {"description": f"{best_label} 의도", "synthetic": [utterance]}
        else:
            info = self.knowledge_bank[best_label]

        action = "existing" if best_label in known_intents else "new"
        latency_ms = (time.perf_counter() - t0) * 1000.0
        return TeacherResponse(
            action=action,
            label=best_label,
            description=info.get("description", f"{best_label} 의도"),
            reason=f"키워드·도메인 매칭 기반 {'기존 의도 보강' if action == 'existing' else '신규 의도 생성'}",
            synthetic_examples=list(info.get("synthetic", [utterance]))[:8],
            latency_ms=latency_ms,
            model_name=self.name,
        )
