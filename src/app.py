#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""NEW-ANTY PC Interactive Self-Improvement Simulator Web UI.

Pure Python standard library (zero external dependencies).
Run:
  python src/app.py --port 8765 --model qwen2.5:1.5b
Then open http://127.0.0.1:8765 in your browser.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import threading
import webbrowser
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Dict, List

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT not in sys.path:
    sys.path.insert(0, ROOT)

from src.data_scenarios import NEW_INTENT_SCENARIOS
from src.simulator import run_live_simulation, run_scalability_stress_test
from src.student import AbstainConfig, SelfGrowingStudent, read_tsv
from src.teacher import MockTeacher, OllamaTeacher


HTML_PAGE = r"""<!DOCTYPE html>
<html lang="ko">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>NEW-ANTY · 자가 개선 판단 모델 시뮬레이터</title>
<style>
  :root {
    --bg: #0b0f17;
    --card: #121927;
    --card2: #172033;
    --border: #25324a;
    --text: #e6eefc;
    --muted: #8ea1c0;
    --accent: #4f8cff;
    --green: #22c55e;
    --amber: #f59e0b;
    --red: #ef4444;
    --purple: #a855f7;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0; font-family: "Pretendard", "Malgun Gothic", -apple-system, sans-serif;
    background: var(--bg); color: var(--text); line-height: 1.5;
  }
  header {
    display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px;
    padding: 18px 28px; border-bottom: 1px solid var(--border); background: #0e1420;
  }
  header h1 { margin: 0; font-size: 20px; font-weight: 700; letter-spacing: -0.3px; }
  header .sub { color: var(--muted); font-size: 13px; margin-top: 2px; }
  .pill {
    display: inline-flex; align-items: center; gap: 6px; padding: 6px 12px;
    border-radius: 999px; font-size: 12px; font-weight: 600; background: var(--card2);
    border: 1px solid var(--border);
  }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--amber); }
  .dot.ok { background: var(--green); }
  .dot.err { background: var(--red); }
  main { max-width: 1280px; margin: 0 auto; padding: 22px 24px 48px; }
  .kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 14px; margin-bottom: 20px; }
  .kpi {
    background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 16px 18px;
  }
  .kpi .lbl { color: var(--muted); font-size: 12px; }
  .kpi .val { font-size: 26px; font-weight: 700; margin-top: 4px; }
  .kpi .hint { color: var(--muted); font-size: 12px; margin-top: 4px; }
  .grid { display: grid; grid-template-columns: 1.15fr 0.85fr; gap: 18px; }
  @media (max-width: 960px) { .grid { grid-template-columns: 1fr; } }
  .card {
    background: var(--card); border: 1px solid var(--border); border-radius: 14px;
    padding: 18px 20px; margin-bottom: 18px;
  }
  .card h2 { margin: 0 0 12px; font-size: 15px; font-weight: 700; display: flex; justify-content: space-between; align-items: center; }
  .row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
  input[type=text], select {
    background: #0c1220; color: var(--text); border: 1px solid var(--border);
    border-radius: 10px; padding: 11px 14px; font-size: 14px; outline: none;
  }
  input[type=text] { flex: 1; min-width: 220px; }
  input[type=text]:focus { border-color: var(--accent); }
  button {
    background: var(--accent); color: #fff; border: none; border-radius: 10px;
    padding: 10px 16px; font-size: 13px; font-weight: 600; cursor: pointer;
    transition: opacity 0.15s;
  }
  button:hover { opacity: 0.9; }
  button:disabled { opacity: 0.45; cursor: not-allowed; }
  button.sec { background: var(--card2); border: 1px solid var(--border); color: var(--text); }
  button.warn { background: #b45309; }
  .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
  .chip {
    background: var(--card2); border: 1px solid var(--border); color: var(--muted);
    padding: 4px 10px; border-radius: 999px; font-size: 12px; cursor: pointer;
  }
  .chip:hover { color: var(--text); border-color: var(--accent); }
  .result-box {
    margin-top: 14px; padding: 14px; border-radius: 12px; background: #0e1524;
    border: 1px solid var(--border); font-size: 13px;
  }
  .badge {
    display: inline-block; padding: 2px 8px; border-radius: 6px; font-size: 11px; font-weight: 700;
  }
  .b-ok { background: rgba(34,197,94,0.18); color: #4ade80; }
  .b-abstain { background: rgba(245,158,11,0.2); color: #fbbf24; }
  .b-new { background: rgba(168,85,247,0.22); color: #d8b4fe; }
  .b-base { background: rgba(79,140,255,0.2); color: #93c5fd; }
  .meter { height: 7px; border-radius: 999px; background: #1c273d; overflow: hidden; margin-top: 4px; }
  .meter > div { height: 100%; background: var(--accent); }
  table { width: 100%; border-collapse: collapse; font-size: 12.5px; }
  th, td { padding: 8px 8px; border-bottom: 1px solid #1e293e; text-align: left; }
  th { color: var(--muted); font-weight: 600; }
  .log-list { max-height: 320px; overflow-y: auto; display: flex; flex-direction: column; gap: 8px; }
  .log-item { padding: 10px 12px; border-radius: 10px; background: #0e1524; border: 1px solid #1f2b42; font-size: 12.5px; }
  svg.chart { width: 100%; height: 220px; display: block; }
  label.chk { display: inline-flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--muted); cursor: pointer; }
</style>
</head>
<body>
<header>
  <div>
    <h1>NEW-ANTY · 자가 개선 판단 모델 시뮬레이터</h1>
    <div class="sub">초경량 온디바이스 Student(384KB 시작) ↔ 1GB 로컬 LLM Teacher 자가 성장 실험실</div>
  </div>
  <div class="row">
    <span class="pill"><span id="ollama-dot" class="dot"></span><span id="ollama-status">Teacher 확인 중...</span></span>
    <button class="sec" onclick="resetModel()">기본 6의도로 초기화</button>
  </div>
</header>

<main>
  <div class="kpis">
    <div class="kpi">
      <div class="lbl">현재 의도(클래스) 수</div>
      <div class="val" id="kpi-classes">-</div>
      <div class="hint" id="kpi-classes-sub">기본 6개 + 자가 확장 0개</div>
    </div>
    <div class="kpi">
      <div class="lbl">Student 모델 크기 (IKM1)</div>
      <div class="val" id="kpi-size">-</div>
      <div class="hint" id="kpi-size-sub">의도 1개 추가당 +64.0 KB</div>
    </div>
    <div class="kpi">
      <div class="lbl">기존 6개 의도 유지 정확도</div>
      <div class="val" id="kpi-base-acc">-</div>
      <div class="hint">1,935문장 홀드아웃 기준</div>
    </div>
    <div class="kpi">
      <div class="lbl">Teacher 호출 / 자립도</div>
      <div class="val" id="kpi-teacher">-</div>
      <div class="hint" id="kpi-teacher-sub">보류 시 1GB 교사 자동 질의</div>
    </div>
  </div>

  <div class="grid">
    <div>
      <div class="card">
        <h2>실시간 발화 테스트 &amp; 자가 학습</h2>
        <div class="row">
          <input id="utterance" type="text" placeholder="한국어 명령을 입력하세요 (예: 오늘 서울 날씨 어때, 거실 불 꺼줘)" onkeydown="if(event.key==='Enter') testUtterance()" />
          <select id="teacher-mode">
            <option value="ollama">Ollama 1GB 교사</option>
            <option value="mock">Mock 교사 (고속)</option>
          </select>
          <button id="btn-test" onclick="testUtterance()">판단하기</button>
        </div>
        <div class="row" style="margin-top:8px;">
          <label class="chk"><input type="checkbox" id="auto-consult" checked /> 판단 보류 시 1GB 교사에게 자동 질문 &amp; 모델에 반영</label>
        </div>
        <div class="chips">
          <span class="chip" onclick="quickTry('엄마한테 전화해줘')">엄마한테 전화해줘 (기존)</span>
          <span class="chip" onclick="quickTry('오늘 서울 날씨 어때')">오늘 서울 날씨 어때 (신규)</span>
          <span class="chip" onclick="quickTry('잔잔한 재즈 음악 틀어줘')">잔잔한 재즈 음악 틀어줘 (신규)</span>
          <span class="chip" onclick="quickTry('거실 불 꺼줘')">거실 불 꺼줘 (신규)</span>
          <span class="chip" onclick="quickTry('내일 아침 7시에 알람 맞춰줘')">내일 아침 7시 알람 (신규)</span>
          <span class="chip" onclick="quickTry('강남역 가는 길 안내해줘')">강남역 길 안내 (신규)</span>
        </div>
        <div id="live-result" class="result-box" style="display:none;"></div>
      </div>

      <div class="card">
        <h2>
          <span>자동 성장 시뮬레이션 (6 → 20 → 50개 의도)</span>
          <div class="row">
            <button id="btn-sim-ollama" onclick="runSim('ollama')">1GB 교사 실전 시뮬레이션</button>
            <button id="btn-sim-mock" class="sec" onclick="runSim('mock')">고속 벤치마크 (6→50)</button>
          </div>
        </h2>
        <div id="sim-status" style="font-size:13px; color:var(--muted); margin-bottom:10px;">
          버튼을 누르면 미학습 신규 의도가 순차 유입되며 용량·정확도·망각 여부를 실시간 측정합니다.
        </div>
        <div id="chart-wrap"></div>
      </div>
    </div>

    <div>
      <div class="card">
        <h2>보유 의도 목록 <span style="font-size:12px; color:var(--muted);" id="intent-count-tag"></span></h2>
        <div style="max-height:290px; overflow-y:auto;">
          <table>
            <thead><tr><th>의도</th><th>구분</th><th>설명</th><th>리플레이</th></tr></thead>
            <tbody id="intent-table"></tbody>
          </table>
        </div>
      </div>

      <div class="card">
        <h2>최근 자가 개선 로그</h2>
        <div id="log-list" class="log-list">
          <div style="color:var(--muted); font-size:12.5px;">아직 상호작용 기록이 없습니다.</div>
        </div>
      </div>
    </div>
  </div>
</main>

<script>
async function api(path, body) {
  const opts = body !== undefined
    ? { method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body) }
    : { method: 'GET' };
  const res = await fetch(path, opts);
  return await res.json();
}

function renderState(s) {
  document.getElementById('kpi-classes').textContent = s.classes + '개';
  const discovered = s.intents.filter(i => i.origin !== 'base').length;
  document.getElementById('kpi-classes-sub').textContent = `기본 6개 + 자가 확장 ${discovered}개`;
  document.getElementById('kpi-size').textContent = `${s.model_kb} KB (${s.model_mb} MB)`;
  document.getElementById('kpi-size-sub').textContent = `32K 환산 ${s.projections.compact_32k_buckets.mb}MB · 공유임베딩 ${s.projections.shared_lowrank_d12.mb}MB`;
  document.getElementById('kpi-base-acc').textContent = s.base_acc !== null ? (s.base_acc * 100).toFixed(2) + '%' : '-';
  document.getElementById('kpi-teacher').textContent = `${s.teacher_calls}회 호출`;
  document.getElementById('kpi-teacher-sub').textContent = `총 테스트 ${s.total_queries}건 중 교사 위임 ${s.teacher_calls}건`;

  const dot = document.getElementById('ollama-dot');
  dot.className = 'dot ' + (s.ollama_ok ? 'ok' : 'err');
  document.getElementById('ollama-status').textContent = s.ollama_msg;

  document.getElementById('intent-count-tag').textContent = `${s.classes}개`;
  document.getElementById('intent-table').innerHTML = s.intents.map(it => `
    <tr>
      <td><strong>${it.label}</strong></td>
      <td><span class="badge ${it.origin === 'base' ? 'b-base' : 'b-new'}">${it.origin === 'base' ? '기본' : '자가확장'}</span></td>
      <td style="color:var(--muted)">${it.description}</td>
      <td>${it.replay_count}건</td>
    </tr>
  `).join('');

  if (s.logs.length > 0) {
    document.getElementById('log-list').innerHTML = s.logs.slice().reverse().map(l => `
      <div class="log-item">
        <div>
          <span class="badge ${l.teacher_called ? 'b-new' : 'b-ok'}">${l.teacher_called ? '교사→자가학습' : '학생 단독처리'}</span>
          <strong style="margin-left:6px;">"${l.text}"</strong>
        </div>
        <div style="color:var(--muted); margin-top:4px;">
          결과: <strong style="color:var(--text)">${l.final_label}</strong>
          ${l.teacher_called ? ` · 교사(${l.teacher_model}, ${l.teacher_ms}ms) +${l.examples_added}문장 학습 · 모델 ${l.model_kb}KB` : ` · 확신도 ${(l.conf*100).toFixed(1)}% · ${l.student_ms}ms`}
        </div>
      </div>
    `).join('');
  }
}

function quickTry(txt) {
  document.getElementById('utterance').value = txt;
  testUtterance();
}

async function testUtterance() {
  const text = document.getElementById('utterance').value.trim();
  if (!text) return;
  const btn = document.getElementById('btn-test');
  btn.disabled = true; btn.textContent = '처리 중...';
  try {
    const data = await api('/api/predict', {
      text,
      auto_consult: document.getElementById('auto-consult').checked,
      teacher_mode: document.getElementById('teacher-mode').value,
    });
    const box = document.getElementById('live-result');
    box.style.display = 'block';
    const p = data.student_before;
    let html = `
      <div class="row" style="justify-content:space-between;">
        <div>
          <span class="badge ${p.abstained ? 'b-abstain' : 'b-ok'}">${p.abstained ? '판단 보류 (ABSTAIN)' : '학생 단독 확정'}</span>
          <strong style="font-size:15px; margin-left:8px;">${p.label}</strong>
          <span style="color:var(--muted); margin-left:6px;">확신도 ${(p.confidence*100).toFixed(1)}% · 마진 ${p.margin.toFixed(2)} · 로짓 ${p.top1_score.toFixed(2)} · 활성특징 ${(p.active_ratio*100).toFixed(1)}% · ${p.latency_ms.toFixed(2)}ms</span>
        </div>
      </div>
      ${p.abstained ? `<div style="color:#fbbf24; margin-top:6px;">보류 사유: ${p.abstain_reasons.join(', ')}</div>` : ''}
    `;
    if (data.teacher) {
      const t = data.teacher;
      const a = data.student_after;
      html += `
        <div style="margin-top:10px; padding-top:10px; border-top:1px solid var(--border);">
          <div><span class="badge b-new">1GB 교사 응답 (${t.model_name}, ${t.latency_ms.toFixed(0)}ms)</span>
            <strong style="margin-left:6px;">${t.label}</strong> (${t.action === 'new' ? '신규 의도 생성' : '기존 의도 보강'}) — ${t.description}
          </div>
          <div style="color:var(--muted); margin-top:4px;">교사 생성 유사 발화 (${t.synthetic_examples.length}개): ${t.synthetic_examples.slice(0,5).join(' / ')}</div>
          <div style="margin-top:6px; color:#4ade80;">
            ✔ 즉시 반영 &amp; 병합 완료 → 재예측: <strong>${a.label}</strong> (확신도 ${(a.confidence*100).toFixed(1)}%, 보류=${a.abstained ? '예' : '아니오'})
          </div>
        </div>
      `;
    }
    box.innerHTML = html;
    renderState(data.state);
  } finally {
    btn.disabled = false; btn.textContent = '판단하기';
  }
}

function drawCharts(report) {
  const pts = report.stress || [];
  if (!pts.length) return;
  const w = 680, h = 210, pad = 42;
  const maxMB = Math.max(1.2, ...pts.map(p => p.model_mb)) * 1.1;
  const xOf = (i) => pad + (i / Math.max(1, pts.length - 1)) * (w - pad * 2);
  const yMB = (v) => h - pad - (v / maxMB) * (h - pad * 1.6);
  const yAcc = (v) => h - pad - (Math.max(0.5, v) - 0.5) / 0.5 * (h - pad * 1.6);

  const mbPath = pts.map((p, i) => `${i===0?'M':'L'}${xOf(i).toFixed(1)},${yMB(p.model_mb).toFixed(1)}`).join(' ');
  const mb32Path = pts.map((p, i) => `${i===0?'M':'L'}${xOf(i).toFixed(1)},${yMB(p.compact_32k_mb).toFixed(1)}`).join(' ');
  const basePath = pts.map((p, i) => `${i===0?'M':'L'}${xOf(i).toFixed(1)},${yAcc(p.base6_acc).toFixed(1)}`).join(' ');
  const newPath = pts.map((p, i) => `${i===0?'M':'L'}${xOf(i).toFixed(1)},${yAcc(p.new_holdout_acc).toFixed(1)}`).join(' ');
  const y1mb = yMB(1.0);

  const live = report.live;
  document.getElementById('chart-wrap').innerHTML = `
    <div style="font-size:12.5px; color:var(--muted); margin-bottom:8px;">
      실전 성장(${live.teacher}): 의도 6→<strong>${live.final_classes}개</strong> · 크기 384KB→<strong>${live.final_mb_v1}MB</strong> ·
      기존6 정확도 <strong>${(live.base6_acc_after*100).toFixed(2)}%</strong> · 신규 홀드아웃 <strong>${(live.new_intents_holdout_acc*100).toFixed(2)}%</strong> ·
      Round2 학생 자립도 <strong>${(live.round2_self_sufficiency_rate*100).toFixed(1)}%</strong>
    </div>
    <svg class="chart" viewBox="0 0 ${w} ${h}">
      <line x1="${pad}" y1="${y1mb}" x2="${w-pad}" y2="${y1mb}" stroke="#f59e0b" stroke-dasharray="4 4" stroke-width="1"/>
      <text x="${w-pad+4}" y="${y1mb+4}" fill="#f59e0b" font-size="10">1MB</text>
      <path d="${mbPath}" fill="none" stroke="#4f8cff" stroke-width="2.5"/>
      <path d="${mb32Path}" fill="none" stroke="#a855f7" stroke-width="2" stroke-dasharray="5 3"/>
      ${pts.map((p, i) => `
        <circle cx="${xOf(i)}" cy="${yMB(p.model_mb)}" r="4" fill="#4f8cff"/>
        <text x="${xOf(i)}" y="${h-12}" fill="#8ea1c0" font-size="10" text-anchor="middle">${p.total_classes}의도</text>
        <text x="${xOf(i)}" y="${yMB(p.model_mb)-8}" fill="#e6eefc" font-size="10" text-anchor="middle">${p.model_mb.toFixed(2)}MB</text>
      `).join('')}
      <text x="${pad}" y="16" fill="#4f8cff" font-size="11">■ 65K버킷 실제 용량 (MB)</text>
      <text x="${pad+165}" y="16" fill="#a855f7" font-size="11">--- 32K버킷 환산</text>
    </svg>
    <svg class="chart" viewBox="0 0 ${w} ${h}" style="margin-top:6px;">
      <path d="${basePath}" fill="none" stroke="#22c55e" stroke-width="2.5"/>
      <path d="${newPath}" fill="none" stroke="#38bdf8" stroke-width="2.5"/>
      ${pts.map((p, i) => `
        <circle cx="${xOf(i)}" cy="${yAcc(p.base6_acc)}" r="4" fill="#22c55e"/>
        <circle cx="${xOf(i)}" cy="${yAcc(p.new_holdout_acc)}" r="4" fill="#38bdf8"/>
        <text x="${xOf(i)}" y="${h-12}" fill="#8ea1c0" font-size="10" text-anchor="middle">${p.total_classes}의도</text>
        <text x="${xOf(i)}" y="${yAcc(p.new_holdout_acc)+15}" fill="#38bdf8" font-size="10" text-anchor="middle">${(p.new_holdout_acc*100).toFixed(1)}%</text>
      `).join('')}
      <text x="${pad}" y="16" fill="#22c55e" font-size="11">■ 기존 6의도 정확도 (망각 체크)</text>
      <text x="${pad+200}" y="16" fill="#38bdf8" font-size="11">■ 신규 확장 의도 홀드아웃 정확도</text>
    </svg>
  `;
}

async function runSim(mode) {
  const st = document.getElementById('sim-status');
  const b1 = document.getElementById('btn-sim-ollama');
  const b2 = document.getElementById('btn-sim-mock');
  b1.disabled = b2.disabled = true;
  st.textContent = mode === 'ollama'
    ? '1GB Ollama 교사 모델과 실전 자가 성장 시뮬레이션 실행 중... (약 20~60초 소요)'
    : '6 → 50개 의도 고속 용량·정확도 벤치마크 실행 중...';
  try {
    const res = await api('/api/simulate', { mode });
    if (res.error) {
      st.textContent = '오류: ' + res.error;
    } else {
      st.textContent = '시뮬레이션 완료! 아래 그래프에서 용량 증가와 정확도 추이를 확인하세요.';
      drawCharts(res.report);
      if (res.state) renderState(res.state);
    }
  } finally {
    b1.disabled = b2.disabled = false;
  }
}

async function resetModel() {
  const s = await api('/api/reset', {});
  document.getElementById('live-result').style.display = 'none';
  renderState(s);
}

(async function init() {
  const s = await api('/api/state');
  renderState(s);
  if (s.last_report) drawCharts(s.last_report);
})();
</script>
</body>
</html>
"""


class AppState:
    def __init__(self, base_model: str, base_test: str, ollama_model: str, ollama_url: str) -> None:
        self.lock = threading.Lock()
        self.base_model = base_model
        self.base_test_path = base_test
        self.base_test_rows = read_tsv(base_test) if os.path.exists(base_test) else []
        self.ollama_model = ollama_model
        self.ollama_url = ollama_url
        self.ollama_teacher = OllamaTeacher(model=ollama_model, base_url=ollama_url)
        self.mock_teacher = MockTeacher(NEW_INTENT_SCENARIOS)
        self.last_report: Dict[str, Any] | None = None
        report_file = os.path.join(ROOT, "results", "simulation_report.json")
        if os.path.exists(report_file):
            try:
                with open(report_file, encoding="utf-8") as fp:
                    self.last_report = json.load(fp)
            except Exception:
                self.last_report = None
        self.reset()

    def reset(self) -> None:
        self.student = SelfGrowingStudent(self.base_model, abstain_config=AbstainConfig())
        self.logs: List[dict] = []
        self.teacher_calls = 0
        self.total_queries = 0
        self.cached_base_acc = (
            self.student.evaluate(self.base_test_rows)["accuracy"]
            if self.base_test_rows else None
        )

    def snapshot(self) -> dict:
        ok, msg = self.ollama_teacher.health_check()
        return {
            "classes": self.student.classes,
            "model_bytes_v1": self.student.model_bytes_v1(),
            "model_kb": round(self.student.model_bytes_v1() / 1024, 1),
            "model_mb": round(self.student.model_bytes_v1() / (1024 * 1024), 3),
            "projections": self.student.size_projections(),
            "base_acc": self.cached_base_acc,
            "teacher_calls": self.teacher_calls,
            "total_queries": self.total_queries,
            "ollama_ok": ok,
            "ollama_msg": msg,
            "intents": [
                {
                    "label": lbl,
                    "origin": self.student.origin.get(lbl, "base"),
                    "description": self.student.descriptions.get(lbl, ""),
                    "replay_count": len(self.student.replay.get(lbl, [])),
                }
                for lbl in self.student.labels
            ],
            "logs": self.logs[-30:],
            "last_report": self.last_report,
        }


def make_handler(state: AppState):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, fmt: str, *args: Any) -> None:
            return

        def _send_json(self, obj: Any, status: int = 200) -> None:
            data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _read_json(self) -> dict:
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length) if length > 0 else b"{}"
            return json.loads(raw.decode("utf-8"))

        def do_GET(self) -> None:
            if self.path == "/" or self.path.startswith("/?"):
                data = HTML_PAGE.encode("utf-8")
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
            elif self.path == "/api/state":
                with state.lock:
                    self._send_json(state.snapshot())
            else:
                self._send_json({"error": "not found"}, 404)

        def do_POST(self) -> None:
            body = self._read_json()
            if self.path == "/api/reset":
                with state.lock:
                    state.reset()
                    self._send_json(state.snapshot())
                return

            if self.path == "/api/predict":
                text = str(body.get("text", "")).strip()
                auto_consult = bool(body.get("auto_consult", True))
                teacher_mode = str(body.get("teacher_mode", "ollama"))
                with state.lock:
                    state.total_queries += 1
                    before = state.student.predict(text)
                    teacher_payload = None
                    after_payload = None
                    final_label = before.label

                    if before.abstained and auto_consult:
                        teacher = state.ollama_teacher if teacher_mode == "ollama" else state.mock_teacher
                        ok, _ = teacher.health_check()
                        if not ok:
                            teacher = state.mock_teacher
                        t_resp = teacher.consult(text, state.student.descriptions, before.top3)
                        state.teacher_calls += 1
                        state.student.absorb_teacher_knowledge(
                            label=t_resp.label,
                            seed_text=text,
                            synthetic_examples=t_resp.synthetic_examples,
                            description=t_resp.description,
                            is_new_class=(t_resp.action == "new"),
                            epochs=35,
                        )
                        state.student.consolidate(eval_rows=state.base_test_rows, min_acc=0.92)
                        if state.base_test_rows:
                            state.cached_base_acc = state.student.evaluate(state.base_test_rows)["accuracy"]
                        after = state.student.predict(text)
                        final_label = after.label
                        teacher_payload = {
                            "action": t_resp.action,
                            "label": t_resp.label,
                            "description": t_resp.description,
                            "reason": t_resp.reason,
                            "synthetic_examples": t_resp.synthetic_examples,
                            "latency_ms": t_resp.latency_ms,
                            "model_name": t_resp.model_name,
                        }
                        after_payload = {
                            "label": after.label,
                            "confidence": after.confidence,
                            "abstained": after.abstained,
                            "margin": after.margin,
                        }
                        state.logs.append({
                            "text": text,
                            "final_label": final_label,
                            "teacher_called": True,
                            "teacher_model": t_resp.model_name,
                            "teacher_ms": round(t_resp.latency_ms, 0),
                            "examples_added": len(t_resp.synthetic_examples),
                            "model_kb": round(state.student.model_bytes_v1() / 1024, 1),
                        })
                    else:
                        state.logs.append({
                            "text": text,
                            "final_label": final_label,
                            "teacher_called": False,
                            "conf": before.confidence,
                            "student_ms": round(before.latency_ms, 2),
                        })

                    self._send_json({
                        "student_before": {
                            "label": before.label,
                            "abstained": before.abstained,
                            "abstain_reasons": before.abstain_reasons,
                            "confidence": before.confidence,
                            "top1_score": before.top1_score,
                            "margin": before.margin,
                            "active_ratio": before.active_ratio,
                            "latency_ms": before.latency_ms,
                            "top3": before.top3,
                        },
                        "teacher": teacher_payload,
                        "student_after": after_payload,
                        "state": state.snapshot(),
                    })
                return

            if self.path == "/api/simulate":
                mode = str(body.get("mode", "mock"))
                try:
                    teacher = state.ollama_teacher if mode == "ollama" else state.mock_teacher
                    if mode == "ollama":
                        ok, msg = teacher.health_check()
                        if not ok:
                            self._send_json({"error": msg}, 400)
                            return
                    live = run_live_simulation(
                        base_model_path=state.base_model,
                        base_test_path=state.base_test_path,
                        teacher=teacher,
                        num_new_intents=10 if mode == "ollama" else 14,
                        verbose=False,
                    )
                    stress = run_scalability_stress_test(
                        base_model_path=state.base_model,
                        base_test_path=state.base_test_path,
                        verbose=False,
                    )
                    report = {"live": live, "stress": stress}
                    with state.lock:
                        state.last_report = report
                        snap = state.snapshot()
                    self._send_json({"report": report, "state": snap})
                except Exception as exc:
                    self._send_json({"error": str(exc)}, 500)
                return

            self._send_json({"error": "not found"}, 404)

    return Handler


def main() -> int:
    ap = argparse.ArgumentParser(description="NEW-ANTY PC Interactive Web Simulator")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--model", default="qwen2.5:1.5b")
    ap.add_argument("--ollama-url", default="http://127.0.0.1:11434")
    ap.add_argument("--no-browser", action="store_true")
    args = ap.parse_args()

    state = AppState(
        base_model=os.path.join(ROOT, "base_model", "model.bin"),
        base_test=os.path.join(ROOT, "data", "base_test.tsv"),
        ollama_model=args.model,
        ollama_url=args.ollama_url,
    )
    server = ThreadingHTTPServer((args.host, args.port), make_handler(state))
    url = f"http://{args.host}:{args.port}"
    print(f"NEW-ANTY 시뮬레이터 서버 시작: {url} (Teacher: {args.model})")
    if not args.no_browser:
        threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n서버 종료")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
