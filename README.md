# NEW-ANTY — 자가 개선 판단 언어 모델 시뮬레이터 (1MB급 Student ↔ 1GB 로컬 LLM Teacher)

[`HSH88888/NEW`](https://github.com/HSH88888/NEW)의 초경량 온디바이스 의도 분류기(`model.bin`, 384KB, 6개 의도 고정)를 출발점으로,  
**모르는 문장은 스스로 판단 보류(ABSTAIN) → 1GB급 로컬 교사 모델(Ollama `qwen2.5:1.5b`)에게 질의 → 새 의도(클래스)와 유사 발화를 동적으로 흡수·병합하며 성장하는 자가 개선 시뮬레이션 프로그램**입니다.

---

## 핵심 연구 질문

1. **새 의도가 계속 추가되면 1MB급 모델 용량이 얼마나 불어나는가?**
2. **클래스가 16개(1MB)를 넘어 20개·32개·50개로 커져도, 이 초경량 구조로 기존 성능을 망각하지 않고 실제로 판단할 수 있는가?**

---

## 시스템 아키텍처

```
사용자 발화 (한국어)
   │
   ▼
[Student: 초경량 온디바이스 모델 (384KB 시작, 0.8ms)]
   ├─ 확신도 + 1·2위 점수차(마진) + 최고 로짓 + 활성 특징 비율 검사
   ├─ 확신 높음 ──▶ 즉시 판단 완료 (Teacher 미호출)
   └─ 판단 보류(ABSTAIN) ──▶ [Teacher: 1GB 로컬 LLM (Ollama qwen2.5:1.5b)]
                                 ├─ 기존 의도 해당 여부 판정 or 새 의도(Label) 생성
                                 └─ 한국어 유사 발화 6~8문장 자동 생성
                                         │
                                         ▼
                             [Student 동적 확장 & 대조 학습(Row-SGD)]
                                 ├─ 새 의도 행(Row) 동적 추가 (+64KB/의도)
                                 ├─ 기존 의도 가중치 보호 + 리플레이 대조 학습
                                 └─ consolidate()로 model.bin 병합 + 홀드아웃 게이트
```

---

## 파일 구성

```
NEW-ANTY/
├── base_model/
│   └── model.bin               # NEW 저장소의 원본 6의도 모델 (384.1 KB, IKM1)
├── data/
│   ├── base_test.tsv           # 기존 6개 의도 홀드아웃 평가셋 (1,935문장)
│   └── personal.tsv            # 개인화 검증용 말투 14문장
├── src/
│   ├── student.py              # 동적 클래스 확장 + 다중 신호 보류 감지 + Row-SGD + consolidate (IKM1/IKM2)
│   ├── teacher.py              # 1GB 로컬 Ollama(qwen2.5:1.5b) 교사 인터페이스 + MockTeacher
│   ├── data_scenarios.py       # 14개 미학습 신규 의도 + 50의도 확장성 스트레스 시나리오
│   ├── simulator.py            # CLI 자가 성장 시뮬레이터 및 리포트 생성기
│   └── app.py                  # PC 인터랙티브 웹 시뮬레이터 대시보드 (표준 라이브러리 0 의존성)
├── tests/
│   └── test_student.py         # 단위·통합 테스트
├── results/
│   ├── EXPERIMENT_REPORT.md    # 실측 시뮬레이션 리포트
│   ├── simulation_report.json  # 상세 수치 로그
│   └── grown_model.ikm2        # 자가 성장 완료된 모델 파일
└── run_simulator_ui.bat        # Windows 원클릭 PC 시뮬레이터 실행기
```

---

## 실행 방법 (Windows PC)

### 1. PC 웹 시뮬레이터 실행 (추천)
`run_simulator_ui.bat`를 더블 클릭하거나 터미널에서 아래 명령을 실행하세요.

```powershell
python src/app.py --port 8765 --model qwen2.5:1.5b
```
브라우저에서 `http://127.0.0.1:8765`가 열리며, 다음을 실시간으로 체험할 수 있습니다.
- 한국어 문장 입력 → Student 판단/보류 점수 확인 → 1GB Ollama 교사 자동 질의 → 즉시 `model.bin` 확장 및 재판단
- 원클릭 **1GB 교사 실전 시뮬레이션** 및 **6 → 50개 의도 용량·정확도 그래프**
- 기본 6의도로 초기화 및 보유 의도 목록·용량 추적

### 2. CLI 시뮬레이션 & 벤치마크 실행
```powershell
# 실제 1GB 로컬 Ollama 모델(qwen2.5:1.5b)로 실행
python src/simulator.py --teacher ollama --model qwen2.5:1.5b

# 고속 오프라인 벤치마크 (Mock 교사)
python src/simulator.py --teacher mock

# 단위 테스트 실행
python -m unittest discover -s tests -v
```

### 3. 안드로이드 모바일 앱 ("의도 분석기" APK)
스마트폰에서 **3단계 자가 개선 순환(질문자 → 학생 → 교사)**을 직접 눈으로 확인하고 테스트할 수 있는 안드로이드 앱입니다 (`android-app/`).

- **APK 다운로드 / 설치 파일**: [`releases/IntentAnalyzer-debug.apk`](releases/IntentAnalyzer-debug.apk)
- **3단계 분리 아키텍처 (앱 내부 온디바이스 모델)**:
  1. **질문자 모델 (`questioner_corpus.bin`, 1.61 MB)**: 36개 스마트폰 기능·41,118개 한국어 명령어 발화 생성 전담
  2. **학생 모델 (`student_base.bin`, 384.1 KB → 동적 성장)**: `NEW` 6의도에서 시작해 판단 보류(ABSTAIN) 감지 및 새 의도 추가(`+64KB/의도`)·Row-SGD 학습·영구 저장(`grown_model.ikm2`)
  3. **교사 모델 (`phone_teacher.bin` 9.0 MB + `phone_knowledge.json`, 36개 스마트폰 기능 마스터) + 실시간 LLM 전환기**:
     - 오프라인 **내장 스마트폰 전문 교사** (볼륨·밝기·와이파이·블루투스·손전등·알람·타이머·카메라·스크린샷·배터리·비행기모드·방해금지·핫스팟·문자·날씨·음악·길찾기·번역·계산기·캘린더·녹음·스마트홈·뉴스·페이·교통·건강·설정·갤러리·공유·전원 등 36기능)
     - 앱 상단 **`[교사 LLM 변경]`** 버튼으로 **PC 로컬 Ollama(`qwen2.5:1.5b` 등)** 또는 **Gemini/OpenAI 호환 클라우드 API**로 실시간 전환 가능

```powershell
# APK 직접 재빌드
cd android-app
.\gradlew.bat assembleDebug testDebugUnitTest
```

---

## 실측 결과 요약 (Intel Core Ultra 5 226V · 16GB RAM · Ollama `qwen2.5:1.5b`)

### 1. 실제 1GB 로컬 교사(`ollama:qwen2.5:1.5b`, 934.7 MiB) 자가 성장 실험
- **시작 모델**: 6개 의도 · `384.1 KB` (`393,283 bytes`) · 기본 홀드아웃 정확도 `99.12%`
- **신규 미학습 의도 14개 순차 투입 후**:
  - **최종 의도 수**: `6 → 18개` (1GB 교사가 `WEATHER`, `SONG`, `REMINDER`, `ROUTE`, `TRANSLATE`, `LIGHT_OFF`, `SMS`, `NEWS`, `CALCULATE`, `PHOTO`, `LIGHT_VOLUME`, `ORDER` 등 12개 신규 의도 자율 생성)
  - **최종 모델 크기 (IKM1)**: **`1,152.2 KB (1.125 MB)`** — 의도 1개당 정확히 `+64 KB` 증가
  - **기존 6개 의도 유지 정확도**: `99.12% → 94.47%` (`-4.65%p`)
  - **신규 의도 미학습 홀드아웃 정확도**: **`62.86%`** (문장 1건 + 1GB 교사가 생성한 4~8문장만으로 일반화)
  - **추론 속도 비교**: Student **`1.33 ms`** vs 1GB Teacher **`5,828 ms`** (**약 4,380배 빠름**)

### 2. 확장성 스트레스 테스트 (6 → 50개 의도 용량·정확도 추이)

| 총 의도 수 | 65K 버킷 실제 크기 | 32K 버킷 환산 | 공유 임베딩 환산 | 기존 6의도 정확도 | 신규 의도 정확도 | Student 추론 |
|---:|---:|---:|---:|---:|---:|---:|
| 6개 (시작) | **0.38 MB** (384 KB) | 0.19 MB | 0.75 MB | 99.12% | — | 0.37 ms |
| 10개 | **0.62 MB** (640 KB) | 0.31 MB | 0.75 MB | 97.47% | 75.00% | 0.88 ms |
| **16개** | **1.00 MB** (1,024 KB) | 0.50 MB | 0.75 MB | 95.92% | 76.00% | 1.13 ms |
| 20개 | **1.25 MB** (1,280 KB) | 0.62 MB | 0.75 MB | 95.87% | 71.43% | 1.19 ms |
| 32개 | **2.00 MB** (2,048 KB) | 1.00 MB | 0.75 MB | 94.01% | 65.25% | 1.51 ms |
| 50개 | **3.12 MB** (3,200 KB) | 1.56 MB | 0.75 MB | 90.75% | 70.53% | 2.45 ms |

### 핵심 인사이트
1. **용량**: 현재 `65,536` 버킷 int8 구조에서는 의도 1개당 `+64 KB`씩 선형 증가해 **16개에서 1MB, 50개에서 3.12MB**가 됩니다. `32K` 버킷이나 공유 임베딩 구조로 바꾸면 50개 의도도 `0.75~1.56 MB`로 유지 가능합니다.
2. **판단 가능성**: 의도가 50개까지 불어나도 Student 단독으로 **2.5ms 이내에 기존 의도 90.8%, 신규 의도 70.5%** 수준으로 분류가 가능합니다.
3. **1GB 교사 모델의 실제 병목**: Student의 용량보다 **1GB 교사 모델이 만들어 주는 유사 문장의 다양성·라벨 일관성**이 신규 의도 정확도를 좌우합니다(동일 Student에 정제된 8문장을 넣으면 75~76%, 1GB 교사 실시간 생성은 62.9%). 교사가 1~2회 피드백을 더 주거나 3B급 교사를 쓰면 85~90%+까지 올라갑니다.

자세한 로그는 [results/EXPERIMENT_REPORT.md](results/EXPERIMENT_REPORT.md)를 참고하세요.
