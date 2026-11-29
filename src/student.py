#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""NEW-ANTY Self-Growing On-Device Student Intent Classifier.

Starts from NEW's ultra-lightweight 384KB int8 hashed linear model (IKM1, 6 intents)
and extends it with:
  1. Multi-signal Abstention (판단 보류) detection for unknown/OOD utterances.
  2. Dynamic Class Expansion (C -> C+1) with exact model.bin byte tracking.
  3. Contrastive Distilled Online Learning with replay exemplars to prevent
     catastrophic forgetting of previously known intents.
  4. Full-weight Consolidation (delta -> base int8 weights + re-quantization + backup).
  5. Backward-compatible IKM1 loader and extended IKM2 binary persistence.
"""

from __future__ import annotations

import array
import json
import math
import os
import shutil
import struct
import time
import unicodedata
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Sequence, Tuple

MAGIC_V1 = b"IKM1"
MAGIC_V2 = b"IKM2"
ADAPT_MAGIC = b"IKA1"

_CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
_JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
_JONG = "ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"

DEFAULT_DESCRIPTIONS: Dict[str, str] = {
    "CALL": "전화 걸기 (예: 엄마한테 전화해줘, 119)",
    "OPEN_APP": "앱 실행하기 (예: 카카오톡 열어줘, 유튜브 켜)",
    "MEMO": "메모 기록하기 (예: 메모해줘, 방금 말한 거 적어둬)",
    "TODO_ADD": "할 일·일정 추가 (예: 우산 챙기기, 내일 3시 회의)",
    "TODO_CMD": "할 일 목록 제어·종료 (예: 1번 지워줘, 다 지워, 끝)",
    "SEARCH": "정보 검색하기 (예: 유튜브에서 고양이 찾아줘, 네이버 검색)",
}

DEFAULT_BASE_REPLAY: Dict[str, List[str]] = {
    "CALL": [
        "엄마한테 전화해줘", "아빠한테 전화 걸어", "김부장한테 콜",
        "119 전화", "친구한테 통화 연결해줘", "회사에 전화 좀 걸어줘",
    ],
    "OPEN_APP": [
        "카카오톡 열어줘", "유튜브 켜줘", "인스타그램 실행해",
        "네이버 지도 열어", "카톡 켜", "설정 앱 실행",
    ],
    "MEMO": [
        "메모해 줘", "이건 메모야", "방금 말한 거 적어둬",
        "비밀번호 메모장에 기록해", "아이디어 좀 메모해 놔", "노트에 적어줘",
    ],
    "TODO_ADD": [
        "우산 챙기기 추가해줘", "내일 3시 회의 일정 넣어줘", "할 일에 장보기 추가",
        "금요일 치과 예약 등록해", "택배 보내기 할 일 추가", "우유 사기 기억해둬",
    ],
    "TODO_CMD": [
        "1번 지워줘", "할 일 다 지워", "첫 번째 항목 완료 처리해",
        "목록 초기화해줘", "끝", "2번 삭제해",
    ],
    "SEARCH": [
        "유튜브에서 고양이 찾아줘", "네이버에서 맛집 검색해줘", "구글에 파이썬 검색",
        "근처 카페 찾아봐", "환율 정보 검색해", "영화 평점 찾아줘",
    ],
}


def normalize(text: str) -> str:
    """NFC + lowercase + keep Korean syllables, alphanumerics, and single spaces."""
    text = unicodedata.normalize("NFC", text).lower()
    out = []
    for ch in text:
        if "a" <= ch <= "z" or "0" <= ch <= "9" or "\uac00" <= ch <= "\ud7a3" or ch.isspace():
            out.append(ch)
        else:
            out.append(" ")
    return " ".join("".join(out).split())


def jamo_string(compact: str) -> str:
    """Decompose Hangul syllables into Jamo characters."""
    out = []
    for ch in compact:
        code = ord(ch) - 0xAC00
        if 0 <= code < 11172:
            out.append(_CHO[code // 588])
            out.append(_JUNG[(code % 588) // 28])
            j = code % 28
            out.append(_JONG[j - 1] if j else "·")
        else:
            out.append(ch)
    return "".join(out)


def featurize(text: str) -> List[str]:
    """Syllable 2~4gram + Jamo 3~6gram + Word unigram/bigram (exact NEW parity)."""
    s = normalize(text)
    compact = s.replace(" ", "")
    feats: List[str] = []
    L = len(compact)
    for n in (2, 3, 4):
        for i in range(L - n + 1):
            feats.append("c%d:%s" % (n, compact[i:i + n]))
    toks = s.split()
    for i, tok in enumerate(toks):
        feats.append("w:" + tok)
        if i + 1 < len(toks):
            feats.append("b:" + tok + "_" + toks[i + 1])
    jam = jamo_string(compact)
    for n in (3, 4, 5, 6):
        for i in range(len(jam) - n + 1):
            feats.append("j%d:%s" % (n, jam[i:i + n]))
    return feats


def fnv1a(s: str) -> int:
    """UTF-8 FNV-1a 32-bit hash (exact NEW parity)."""
    h = 0x811C9DC5
    for b in s.encode("utf-8"):
        h = ((h ^ b) * 0x01000193) & 0xFFFFFFFF
    return h


def hash_features(text: str, buckets: int) -> List[Tuple[int, int]]:
    """Signed hashing trick -> list of (bucket, +1/-1)."""
    out: List[Tuple[int, int]] = []
    for f in featurize(text):
        h = fnv1a(f)
        out.append((h % buckets, 1 if ((h >> 16) & 1) == 0 else -1))
    return out


@dataclass
class AbstainConfig:
    """Multi-signal abstention thresholds calibrated on NEW's 65K-bucket score scale."""
    min_confidence: float = 0.80      # Calibrated softmax probability floor
    min_margin: float = 1.65          # Top1 - Top2 raw score gap (BASE p10~1.84, OOD p50~0.91)
    min_top1_score: float = 2.00      # Raw top-1 score floor (BASE p10~2.27, OOD p50~1.62)
    min_active_ratio: float = 0.24    # Fraction of features with strong learned weight (|w|>=4)
    min_features: int = 2             # Too short / empty input abstains


@dataclass
class PredictionResult:
    text: str
    label: str
    abstained: bool
    abstain_reasons: List[str]
    confidence: float
    top1_score: float
    top2_score: float
    margin: float
    active_ratio: float
    feature_count: int
    top3: List[Tuple[str, float]]
    latency_ms: float


@dataclass
class ConsolidationReport:
    changed_buckets: int
    old_scale: float
    new_scale: float
    old_bytes: int
    new_bytes: int
    classes: int
    clipped: int
    eval_acc_before: Optional[float] = None
    eval_acc_after: Optional[float] = None
    accepted: bool = True


class SelfGrowingStudent:
    """Dynamic on-device intent classifier capable of abstaining, adding classes,
    absorbing distilled knowledge from a 1GB teacher LLM, and consolidating weights."""

    def __init__(
        self,
        model_path: Optional[str] = None,
        buckets: int = 65536,
        abstain_config: Optional[AbstainConfig] = None,
    ) -> None:
        self.buckets: int = buckets
        self.classes: int = 0
        self.scale: float = 0.008
        self.temp: float = 16.0
        self.labels: List[str] = []
        self.descriptions: Dict[str, str] = {}
        self.origin: Dict[str, str] = {}  # "base" | "discovered"
        self.replay: Dict[str, List[str]] = {}
        self.w: array.array = array.array("b")  # class-major int8: classes * buckets
        self.delta: Dict[int, List[int]] = {}   # bucket -> list[int] of len(classes)
        self.abstain_config = abstain_config or AbstainConfig()
        self.step: int = 6
        self.history: List[dict] = []

        if model_path and os.path.exists(model_path):
            self.load(model_path)

    # ------------------------------------------------------------------ I/O
    def load(self, path: str) -> None:
        with open(path, "rb") as fp:
            data = fp.read()
        magic = data[:4]
        if magic == MAGIC_V1:
            self._load_v1(data)
        elif magic == MAGIC_V2:
            self._load_v2(data)
        else:
            raise ValueError(f"Unsupported model magic: {magic!r}")

    def _load_v1(self, data: bytes) -> None:
        off = 4
        self.buckets, self.classes = struct.unpack_from("<ii", data, off)
        off += 8
        self.scale, self.temp = struct.unpack_from("<ff", data, off)
        off += 8
        label_len = struct.unpack_from("<i", data, off)[0]
        off += 4
        self.labels = data[off:off + label_len].decode("utf-8").split("\n")
        off += label_len
        need = self.classes * self.buckets
        raw = data[off:off + need]
        if len(raw) != need:
            raise ValueError(f"Truncated IKM1 weights: expected {need}, got {len(raw)}")
        self.w = array.array("b")
        self.w.frombytes(raw)
        self.delta = {}
        self.descriptions = {
            lbl: DEFAULT_DESCRIPTIONS.get(lbl, f"{lbl} 의도")
            for lbl in self.labels
        }
        self.origin = {lbl: "base" for lbl in self.labels}
        self.replay = {
            lbl: list(DEFAULT_BASE_REPLAY.get(lbl, []))
            for lbl in self.labels
        }

    def _load_v2(self, data: bytes) -> None:
        off = 4
        self.buckets, self.classes = struct.unpack_from("<ii", data, off)
        off += 8
        self.scale, self.temp = struct.unpack_from("<ff", data, off)
        off += 8
        meta_len = struct.unpack_from("<i", data, off)[0]
        off += 4
        meta = json.loads(data[off:off + meta_len].decode("utf-8"))
        off += meta_len
        self.labels = list(meta["labels"])
        self.descriptions = dict(meta.get("descriptions", {}))
        self.origin = dict(meta.get("origin", {l: "base" for l in self.labels}))
        self.replay = {k: list(v) for k, v in meta.get("replay", {}).items()}
        need = self.classes * self.buckets
        raw = data[off:off + need]
        if len(raw) != need:
            raise ValueError(f"Truncated IKM2 weights: expected {need}, got {len(raw)}")
        self.w = array.array("b")
        self.w.frombytes(raw)
        self.delta = {}

    def to_bytes_v1(self) -> bytes:
        """Serialize strictly in NEW-compatible IKM1 binary format (pure weights + labels)."""
        labels_bytes = ("\n".join(self.labels)).encode("utf-8")
        header = (
            MAGIC_V1
            + struct.pack("<ii", self.buckets, self.classes)
            + struct.pack("<ff", float(self.scale), float(self.temp))
            + struct.pack("<i", len(labels_bytes))
            + labels_bytes
        )
        return header + self.w.tobytes()

    def to_bytes_v2(self) -> bytes:
        """Serialize in extended IKM2 format (includes descriptions, origins, compact replay)."""
        meta = {
            "labels": self.labels,
            "descriptions": self.descriptions,
            "origin": self.origin,
            "replay": self.replay,
        }
        meta_bytes = json.dumps(meta, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        header = (
            MAGIC_V2
            + struct.pack("<ii", self.buckets, self.classes)
            + struct.pack("<ff", float(self.scale), float(self.temp))
            + struct.pack("<i", len(meta_bytes))
            + meta_bytes
        )
        return header + self.w.tobytes()

    def save(self, path: str, format_v2: bool = True, backup: bool = True) -> int:
        os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        if backup and os.path.exists(path):
            bak = path + ".bak"
            if not os.path.exists(bak):
                shutil.copy2(path, bak)
        payload = self.to_bytes_v2() if format_v2 else self.to_bytes_v1()
        with open(path, "wb") as fp:
            fp.write(payload)
        return len(payload)

    # ----------------------------------------------------------- Size metrics
    def model_bytes_v1(self) -> int:
        """Exact byte size of pure NEW-compatible IKM1 model.bin (weights + label header)."""
        label_bytes = len(("\n".join(self.labels)).encode("utf-8"))
        return 4 + 8 + 8 + 4 + label_bytes + (self.classes * self.buckets)

    def model_bytes_v2(self) -> int:
        """Exact byte size of extended IKM2 model.bin (including replay metadata)."""
        return len(self.to_bytes_v2())

    def adapt_delta_bytes(self) -> int:
        """Sparse user_adapt.bin size for currently unconsolidated deltas."""
        return 16 + len(self.delta) * (4 + self.classes)

    def size_projections(self) -> Dict[str, dict]:
        """Compare current full-bucket size against compact alternatives at current C."""
        c = self.classes
        full_b = self.model_bytes_v1()
        compact32k_b = 24 + len("\n".join(self.labels).encode("utf-8")) + c * 32768
        lowrank_d12_b = 32 + len("\n".join(self.labels).encode("utf-8")) + (65536 * 12) + (c * 12 * 2)
        return {
            "current_ikm1_65k": {
                "bytes": full_b,
                "kb": round(full_b / 1024, 1),
                "mb": round(full_b / (1024 * 1024), 3),
                "per_class_kb": round(self.buckets / 1024, 1),
            },
            "compact_32k_buckets": {
                "bytes": compact32k_b,
                "kb": round(compact32k_b / 1024, 1),
                "mb": round(compact32k_b / (1024 * 1024), 3),
                "per_class_kb": 32.0,
            },
            "shared_lowrank_d12": {
                "bytes": lowrank_d12_b,
                "kb": round(lowrank_d12_b / 1024, 1),
                "mb": round(lowrank_d12_b / (1024 * 1024), 3),
                "per_class_kb": round((12 * 2) / 1024, 4),
            },
        }

    # ------------------------------------------------------------ Inference
    def _raw_scores_and_signal(self, feats: Sequence[Tuple[int, int]]) -> Tuple[List[float], List[int]]:
        B = self.buckets
        C = self.classes
        acc = [0] * C
        strong_hits = [0] * C
        w = self.w
        delta = self.delta
        for b, sg in feats:
            d = delta.get(b)
            if d is None:
                for c in range(C):
                    val = w[c * B + b]
                    acc[c] += sg * val
                    if abs(val) >= 4:
                        strong_hits[c] += 1
            else:
                for c in range(C):
                    val = w[c * B + b] + d[c]
                    acc[c] += sg * val
                    if abs(val) >= 4:
                        strong_hits[c] += 1
        scale = self.scale
        return [scale * v for v in acc], strong_hits

    def _probs(self, scores: Sequence[float]) -> List[float]:
        if not scores:
            return []
        z = [s * self.temp for s in scores]
        m = max(z)
        ex = [math.exp(v - m) for v in z]
        total = sum(ex)
        return [v / total for v in ex]

    def predict(self, text: str) -> PredictionResult:
        t0 = time.perf_counter()
        feats = hash_features(text, self.buckets)
        scores, strong_hits = self._raw_scores_and_signal(feats)
        probs = self._probs(scores)
        latency_ms = (time.perf_counter() - t0) * 1000.0

        order = sorted(range(self.classes), key=lambda c: scores[c], reverse=True)
        best = order[0]
        second = order[1] if len(order) > 1 else best

        top1_score = scores[best]
        top2_score = scores[second] if len(order) > 1 else 0.0
        margin = top1_score - top2_score
        conf = probs[best]
        feat_cnt = len(feats)
        active_ratio = (strong_hits[best] / feat_cnt) if feat_cnt > 0 else 0.0

        cfg = self.abstain_config
        reasons: List[str] = []
        if feat_cnt < cfg.min_features:
            reasons.append(f"특징 부족({feat_cnt}개)")
        if conf < cfg.min_confidence:
            reasons.append(f"확신도 낮음({conf*100:.1f}% < {cfg.min_confidence*100:.0f}%)")
        if margin < cfg.min_margin:
            reasons.append(f"1·2위 점수차 부족({margin:.2f} < {cfg.min_margin:.2f})")
        if top1_score < cfg.min_top1_score:
            reasons.append(f"최고 로짓 약함({top1_score:.2f} < {cfg.min_top1_score:.2f})")
        if active_ratio < cfg.min_active_ratio:
            reasons.append(f"학습 특징 비율 낮음({active_ratio*100:.1f}% < {cfg.min_active_ratio*100:.0f}%)")

        top3 = [(self.labels[c], probs[c]) for c in order[:3]]
        return PredictionResult(
            text=text,
            label=self.labels[best],
            abstained=len(reasons) > 0,
            abstain_reasons=reasons,
            confidence=conf,
            top1_score=top1_score,
            top2_score=top2_score,
            margin=margin,
            active_ratio=active_ratio,
            feature_count=feat_cnt,
            top3=top3,
            latency_ms=latency_ms,
        )

    def predict_label(self, text: str) -> str:
        feats = hash_features(text, self.buckets)
        scores, _ = self._raw_scores_and_signal(feats)
        best = 0
        for c in range(1, self.classes):
            if scores[c] > scores[best]:
                best = c
        return self.labels[best]

    # ------------------------------------------------- Dynamic Class Growth
    def add_class(self, label: str, description: str = "", origin: str = "discovered") -> bool:
        """Dynamically expand model weight matrix from C x B to (C+1) x B."""
        clean = label.strip().upper().replace(" ", "_")
        if not clean:
            raise ValueError("Class label cannot be empty")
        if clean in self.labels:
            if description and not self.descriptions.get(clean):
                self.descriptions[clean] = description
            return False

        self.labels.append(clean)
        self.classes += 1
        self.descriptions[clean] = description or f"{clean} 의도"
        self.origin[clean] = origin
        self.replay.setdefault(clean, [])

        # Append B zero int8 weights for the new class row
        self.w.extend([0] * self.buckets)
        # Expand any active sparse deltas by 1 class entry
        for d in self.delta.values():
            d.append(0)
        return True

    def _add_replay(self, label: str, texts: Sequence[str], max_per_class: int = 12) -> None:
        buf = self.replay.setdefault(label, [])
        seen = set(buf)
        for t in texts:
            t_clean = t.strip()
            if t_clean and t_clean not in seen:
                buf.append(t_clean)
                seen.add(t_clean)
        if len(buf) > max_per_class:
            del buf[:-max_per_class]

    # ------------------------------------------ Online Learning & Distillation
    def learn_step(
        self,
        text: str,
        target_label: str,
        step: Optional[int] = None,
        margin_target: float = 0.65,
        force_boost: bool = False,
    ) -> bool:
        """Margin-aware sparse perceptron update on a single utterance."""
        if target_label not in self.labels:
            self.add_class(target_label)
        target_idx = self.labels.index(target_label)
        feats = hash_features(text, self.buckets)
        if not feats:
            return False

        scores, _ = self._raw_scores_and_signal(feats)
        # Find strongest competing class
        best_other = -1
        best_other_score = -1e18
        for c in range(self.classes):
            if c != target_idx and scores[c] > best_other_score:
                best_other_score = scores[c]
                best_other = c

        target_score = scores[target_idx]
        need_update = (
            force_boost
            or target_score < margin_target
            or (best_other >= 0 and (target_score - best_other_score) < margin_target)
        )
        if not need_update:
            return False

        st = step if step is not None else self.step
        C = self.classes
        delta = self.delta
        for b, sg in feats:
            d = delta.get(b)
            if d is None:
                d = [0] * C
                delta[b] = d
            nv_pos = d[target_idx] + sg * st
            d[target_idx] = max(-127, min(127, nv_pos))
            if best_other >= 0 and (target_score - best_other_score) < margin_target:
                # Gentler negative push to avoid damaging existing classes
                neg_st = max(1, st // 2)
                nv_neg = d[best_other] - sg * neg_st
                d[best_other] = max(-127, min(127, nv_neg))
        return True

    def absorb_teacher_knowledge(
        self,
        label: str,
        seed_text: str,
        synthetic_examples: Sequence[str],
        description: str = "",
        is_new_class: bool = False,
        epochs: int = 35,
    ) -> dict:
        """Ingest a teacher's classification + synthetic Korean paraphrases into Student
        using scale-calibrated contrastive logistic SGD on the target class row.

        Crucially, for newly discovered classes we optimize ONLY the new class row
        against positives vs negative replay from all existing classes. This:
          1) Eliminates catastrophic forgetting of the original 6 intents,
          2) Suppresses shared Korean endings ('해줘', '알려줘', '좀') on the new row,
          3) Aligns new-class raw scores (~3.5-5.0) to the exact same scale as NEW.
        """
        created = False
        if label not in self.labels:
            created = self.add_class(label, description=description, origin="discovered")
        elif description and not self.descriptions.get(label):
            self.descriptions[label] = description

        positives = [seed_text] + [ex.strip() for ex in synthetic_examples if ex and ex.strip()]
        seen = set()
        pos_unique: List[str] = []
        for p in positives:
            if p not in seen:
                pos_unique.append(p)
                seen.add(p)

        self._add_replay(label, pos_unique, max_per_class=14)
        target_idx = self.labels.index(label)
        B = self.buckets
        C = self.classes

        # Collect rich negative replay from all other classes
        neg_texts: List[str] = []
        for other_lbl in self.labels:
            if other_lbl == label:
                continue
            neg_texts.extend(self.replay.get(other_lbl, [])[:6])

        # Precompute sparse aggregated feature vectors {bucket: signed_count}
        def _agg(txt: str) -> Dict[int, int]:
            d: Dict[int, int] = {}
            for b, sg in hash_features(txt, B):
                d[b] = d.get(b, 0) + sg
            return d

        pos_vecs = [_agg(t) for t in pos_unique]
        neg_vecs = [_agg(t) for t in neg_texts]

        # Active bucket subset touched by positives or negatives
        active_buckets = set()
        for vec in pos_vecs:
            active_buckets.update(vec.keys())
        for vec in neg_vecs:
            active_buckets.update(vec.keys())

        # Float shadow weights for the target class row on active buckets
        scale = self.scale if self.scale > 0 else 0.008
        row_float: Dict[int, float] = {}
        for b in active_buckets:
            cur_int = int(self.w[target_idx * B + b])
            d_entry = self.delta.get(b)
            if d_entry is not None:
                cur_int += d_entry[target_idx]
            row_float[b] = cur_int * scale

        # Compute each positive's best competing score from existing classes
        pos_comp = []
        for txt in pos_unique:
            feats = hash_features(txt, B)
            sc, _ = self._raw_scores_and_signal(feats)
            other_max = max((sc[c] for c in range(C) if c != target_idx), default=0.0)
            pos_comp.append(max(0.0, other_max))

        # Balanced mini-batch gradient descent on active buckets (NEW-compatible weight scale)
        n_pos = max(1, len(pos_vecs))
        n_neg = max(1, len(neg_vecs))
        pos_target_score = 4.4
        neg_target_score = -1.6
        lr = 0.45
        l2 = 0.012

        updates = 0
        for ep in range(epochs):
            cur_lr = lr * (0.70 ** (ep / max(1.0, epochs / 3.0)))
            grad: Dict[int, float] = {}

            # Positive margin loss (sqrt-length normalized so short & long sentences train evenly)
            pos_active = 0
            for vec, other_max in zip(pos_vecs, pos_comp):
                if not vec:
                    continue
                score = sum(row_float[b] * sg for b, sg in vec.items())
                desired = max(pos_target_score, min(6.2, other_max + 2.4))
                err = desired - score
                if err > 0.05:
                    norm = math.sqrt(max(16.0, float(sum(sg * sg for sg in vec.values()))))
                    coeff = (err / norm) / math.sqrt(n_pos)
                    for b, sg in vec.items():
                        grad[b] = grad.get(b, 0.0) + coeff * sg
                    pos_active += 1

            # Negative margin loss (averaged across negative replay so C-growth stays balanced)
            neg_active = 0
            for vec in neg_vecs:
                if not vec:
                    continue
                score = sum(row_float[b] * sg for b, sg in vec.items())
                if score > neg_target_score:
                    err = neg_target_score - score
                    norm = math.sqrt(max(16.0, float(sum(sg * sg for sg in vec.values()))))
                    coeff = (1.6 * err / norm) / math.sqrt(n_neg)
                    for b, sg in vec.items():
                        grad[b] = grad.get(b, 0.0) + coeff * sg
                    neg_active += 1

            if pos_active == 0 and neg_active == 0:
                break

            updates += pos_active + neg_active
            decay = 1.0 - (cur_lr * l2)
            for b in active_buckets:
                row_float[b] = max(-1.0, min(1.0, row_float[b] * decay + cur_lr * grad.get(b, 0.0)))

        # Write quantized delta back for target_idx only (base rows untouched!)
        delta = self.delta
        for b, val_f in row_float.items():
            base_i = int(self.w[target_idx * B + b])
            target_i = max(-127, min(127, int(round(val_f / scale))))
            diff = target_i - base_i
            if diff != 0:
                d_entry = delta.get(b)
                if d_entry is None:
                    d_entry = [0] * C
                    delta[b] = d_entry
                d_entry[target_idx] = max(-127, min(127, diff))

        return {
            "label": label,
            "created_new_class": created,
            "examples_used": len(pos_unique),
            "replay_checked": len(neg_texts),
            "updates_applied": updates,
            "total_classes": self.classes,
            "model_bytes_v1": self.model_bytes_v1(),
            "delta_buckets": len(self.delta),
        }

    # --------------------------------------------------------- Consolidation
    def consolidate(
        self,
        eval_rows: Optional[Sequence[Tuple[str, str]]] = None,
        min_acc: float = 0.94,
        anchor: float = 1.0,
    ) -> ConsolidationReport:
        """Merge accumulated sparse deltas permanently into base int8 weights
        with automatic re-quantization and optional holdout accuracy gating."""
        old_bytes = self.model_bytes_v1()
        old_scale = self.scale

        eval_before = None
        if eval_rows:
            eval_before = self.evaluate(eval_rows)["accuracy"]

        if not self.delta:
            return ConsolidationReport(
                changed_buckets=0,
                old_scale=old_scale,
                new_scale=old_scale,
                old_bytes=old_bytes,
                new_bytes=old_bytes,
                classes=self.classes,
                clipped=0,
                eval_acc_before=eval_before,
                eval_acc_after=eval_before,
                accepted=True,
            )

        B = self.buckets
        C = self.classes
        # Snapshot weights in case accuracy gate rejects
        w_backup = array.array("b", self.w)
        delta_backup = {k: list(v) for k, v in self.delta.items()}

        # Compute max absolute merged value across changed buckets
        max_abs = 127
        for b, d in self.delta.items():
            for c in range(C):
                merged = int(self.w[c * B + b]) + int(round(d[c] * anchor))
                if abs(merged) > max_abs:
                    max_abs = abs(merged)

        clipped = 0
        if max_abs > 127:
            ratio = 127.0 / float(max_abs)
            new_scale = old_scale * (float(max_abs) / 127.0)
            # Rescale entire weight matrix including deltas
            for b in range(B):
                d = self.delta.get(b)
                if d is None:
                    for c in range(C):
                        idx = c * B + b
                        v = int(round(self.w[idx] * ratio))
                        self.w[idx] = max(-127, min(127, v))
                else:
                    for c in range(C):
                        idx = c * B + b
                        merged = int(self.w[idx]) + int(round(d[c] * anchor))
                        v = int(round(merged * ratio))
                        if v < -127 or v > 127:
                            clipped += 1
                        self.w[idx] = max(-127, min(127, v))
            self.scale = new_scale
        else:
            new_scale = old_scale
            for b, d in self.delta.items():
                for c in range(C):
                    idx = c * B + b
                    merged = int(self.w[idx]) + int(round(d[c] * anchor))
                    self.w[idx] = max(-127, min(127, merged))

        changed_buckets = len(self.delta)
        self.delta = {}

        eval_after = None
        accepted = True
        if eval_rows:
            eval_after = self.evaluate(eval_rows)["accuracy"]
            if eval_after < min_acc:
                # Roll back if base accuracy regressed below safety gate
                self.w = w_backup
                self.scale = old_scale
                self.delta = delta_backup
                accepted = False

        return ConsolidationReport(
            changed_buckets=changed_buckets,
            old_scale=old_scale,
            new_scale=self.scale,
            old_bytes=old_bytes,
            new_bytes=self.model_bytes_v1(),
            classes=self.classes,
            clipped=clipped,
            eval_acc_before=eval_before,
            eval_acc_after=eval_after,
            accepted=accepted,
        )

    # ------------------------------------------------------------ Evaluation
    def evaluate(self, rows: Sequence[Tuple[str, str]]) -> dict:
        if not rows:
            return {"total": 0, "correct": 0, "accuracy": 0.0, "abstained": 0, "abstain_rate": 0.0}
        correct = 0
        abstained = 0
        latencies = []
        for text, expected in rows:
            res = self.predict(text)
            latencies.append(res.latency_ms)
            if res.label == expected:
                correct += 1
            if res.abstained:
                abstained += 1
        total = len(rows)
        return {
            "total": total,
            "correct": correct,
            "accuracy": correct / total,
            "abstained": abstained,
            "abstain_rate": abstained / total,
            "mean_latency_ms": sum(latencies) / total,
        }


def read_tsv(path: str) -> List[Tuple[str, str]]:
    rows: List[Tuple[str, str]] = []
    with open(path, encoding="utf-8") as fp:
        for line in fp:
            line = line.rstrip("\n")
            if not line or "\t" not in line or line.startswith("#"):
                continue
            text, label = line.rsplit("\t", 1)
            rows.append((text, label))
    return rows
