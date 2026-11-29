package com.newanty.intentanalyzer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.newanty.intentanalyzer.engine.AbsorbReport
import com.newanty.intentanalyzer.engine.GeneratedQuestion
import com.newanty.intentanalyzer.engine.IntentInfo
import com.newanty.intentanalyzer.engine.PhoneFunctionKnowledge
import com.newanty.intentanalyzer.engine.QuestionerAgent
import com.newanty.intentanalyzer.engine.SelfGrowingStudent
import com.newanty.intentanalyzer.engine.StudentPrediction
import com.newanty.intentanalyzer.engine.TeacherAdvice
import com.newanty.intentanalyzer.engine.TeacherAgent
import com.newanty.intentanalyzer.engine.TeacherBackend
import com.newanty.intentanalyzer.engine.TeacherConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class LoopPhase(val label: String) {
    IDLE("대기 중"),
    QUESTIONING("① 질문자 발화 생성"),
    STUDENT_JUDGING("② 학생 모델 1차 판단"),
    TEACHER_CONSULTING("③ 교사 모델 분석·지식 생성"),
    STUDENT_LEARNING("④ 학생 가중치 갱신·용량 확장"),
    VERIFIED("⑤ 자가 개선 완료·검증"),
}

data class CycleLogEntry(
    val id: Int,
    val source: String, // "질문자(2.4MB)" | "사용자 직접 입력"
    val question: String,
    val questionDomainHint: String?,
    val studentBefore: StudentPrediction,
    val teacherAdvice: TeacherAdvice?,
    val absorbReport: AbsorbReport?,
    val studentAfter: StudentPrediction?,
    val modelBytesAfter: Int,
    val totalClassesAfter: Int,
)

data class GrowthPoint(
    val step: Int,
    val classes: Int,
    val modelKb: Float,
    val selfSufficiencyPct: Float,
)

data class AnalyzerUiState(
    val isReady: Boolean = false,
    val loadingMessage: String = "3단계 자가 개선 모델 로딩 중...",
    val isAutoRunning: Boolean = false,
    val isBusyStep: Boolean = false,
    val loopPhase: LoopPhase = LoopPhase.IDLE,
    val preferUnlearned: Boolean = true,
    val stepDelayMs: Long = 1100L,
    val teacherConfig: TeacherConfig = TeacherConfig(),
    val studentClasses: Int = 6,
    val studentBytesV1: Int = 393283,
    val questionerBytes: Int = 0,
    val questionerUtterances: Int = 0,
    val teacherModelBytes: Int = 0,
    val teacherFunctionCount: Int = 36,
    val totalSteps: Int = 0,
    val studentSoloCount: Int = 0,
    val teacherConsultCount: Int = 0,
    val lastStudentMs: Double = 0.0,
    val lastTeacherMs: Double = 0.0,
    val latestCycle: CycleLogEntry? = null,
    val intents: List<IntentInfo> = emptyList(),
    val teacherFunctions: List<PhoneFunctionKnowledge> = emptyList(),
    val correctionCount: Int = 0,
    val logs: List<CycleLogEntry> = emptyList(),
    val growthHistory: List<GrowthPoint> = emptyList(),
    val statusBanner: String = "자동 순환을 시작하거나 문장을 직접 입력해 보세요.",
)

class AnalyzerViewModel(application: Application) : AndroidViewModel(application) {
    private val student = SelfGrowingStudent()
    private val questioner = QuestionerAgent()
    private val teacher = TeacherAgent()

    private val grownFile = File(application.filesDir, "grown_model.ikm2")
    private val _uiState = MutableStateFlow(AnalyzerUiState())
    val uiState: StateFlow<AnalyzerUiState> = _uiState.asStateFlow()

    private var autoJob: Job? = null
    private var cycleCounter = 0

    init {
        loadModels()
    }

    private fun loadModels() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val assets = getApplication<Application>().assets
                _uiState.update { it.copy(loadingMessage = "① 학생 모델(384KB) 로드 중...") }
                if (grownFile.exists()) {
                    student.loadFromFile(grownFile)
                } else {
                    assets.open("student_base.bin").use { student.loadFromStream(it) }
                }

                _uiState.update { it.copy(loadingMessage = "② 질문자 모델(2.4MB) 로드 중...") }
                assets.open("questioner_corpus.bin").use { questioner.loadFromStream(it) }

                _uiState.update { it.copy(loadingMessage = "③ 스마트폰 전문 교사 모델(36기능) 로드 중...") }
                assets.open("phone_teacher.bin").use { wStream ->
                    assets.open("phone_knowledge.json").use { kStream ->
                        teacher.loadOnDeviceTeacher(wStream, kStream)
                    }
                }

                val initPoint = GrowthPoint(
                    step = 0,
                    classes = student.classes,
                    modelKb = student.modelBytesV1() / 1024f,
                    selfSufficiencyPct = 0f,
                )

                _uiState.update {
                    it.copy(
                        isReady = true,
                        loadingMessage = "",
                        studentClasses = student.classes,
                        studentBytesV1 = student.modelBytesV1(),
                        questionerBytes = questioner.modelBytes,
                        questionerUtterances = questioner.totalUtterances,
                        teacherModelBytes = teacher.teacherWeightsBytes + teacher.teacherKnowledgeBytes,
                        teacherFunctionCount = teacher.totalPhoneFunctions(),
                        teacherFunctions = teacher.phoneFunctions(),
                        intents = student.getIntentList(),
                        growthHistory = listOf(initPoint),
                        statusBanner = "준비 완료! 3단계 자가 개선 순환을 시작해 보세요.",
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isReady = false,
                        loadingMessage = "모델 로드 오류: ${e.message}",
                    )
                }
            }
        }
    }

    fun updateTeacherConfig(newConfig: TeacherConfig) {
        _uiState.update {
            it.copy(
                teacherConfig = newConfig,
                statusBanner = "교사 모델 실시간 변경: ${newConfig.backend.displayName}",
            )
        }
    }

    fun setPreferUnlearned(prefer: Boolean) {
        _uiState.update { it.copy(preferUnlearned = prefer) }
    }

    fun setStepDelay(delayMs: Long) {
        _uiState.update { it.copy(stepDelayMs = delayMs) }
    }

    fun toggleAutoLoop() {
        if (_uiState.value.isAutoRunning) {
            stopAutoLoop()
        } else {
            startAutoLoop()
        }
    }

    fun startAutoLoop() {
        if (!_uiState.value.isReady || _uiState.value.isAutoRunning) return
        _uiState.update { it.copy(isAutoRunning = true, statusBanner = "3단계 자가 개선 자동 순환 실행 중...") }
        autoJob = viewModelScope.launch {
            while (isActive && _uiState.value.isAutoRunning) {
                executeOneCycle(manualText = null)
                val wait = _uiState.value.stepDelayMs
                delay(wait)
            }
        }
    }

    fun stopAutoLoop() {
        autoJob?.cancel()
        autoJob = null
        _uiState.update {
            it.copy(
                isAutoRunning = false,
                loopPhase = LoopPhase.IDLE,
                statusBanner = "자동 순환 일시정지됨",
            )
        }
    }

    fun runSingleQuestionerStep() {
        if (!_uiState.value.isReady || _uiState.value.isBusyStep) return
        viewModelScope.launch {
            executeOneCycle(manualText = null)
        }
    }

    fun testManualUtterance(text: String) {
        val clean = text.trim()
        if (!_uiState.value.isReady || clean.isEmpty() || _uiState.value.isBusyStep) return
        stopAutoLoop()
        viewModelScope.launch {
            executeOneCycle(manualText = clean)
        }
    }

    fun resetStudentToBase() {
        stopAutoLoop()
        viewModelScope.launch(Dispatchers.IO) {
            if (grownFile.exists()) grownFile.delete()
            getApplication<Application>().assets.open("student_base.bin").use {
                student.loadFromStream(it)
            }
            cycleCounter = 0
            val initPoint = GrowthPoint(0, student.classes, student.modelBytesV1() / 1024f, 0f)
            _uiState.update {
                it.copy(
                    loopPhase = LoopPhase.IDLE,
                    studentClasses = student.classes,
                    studentBytesV1 = student.modelBytesV1(),
                    totalSteps = 0,
                    studentSoloCount = 0,
                    teacherConsultCount = 0,
                    latestCycle = null,
                    intents = student.getIntentList(),
                    logs = emptyList(),
                    growthHistory = listOf(initPoint),
                    statusBanner = "학생 모델을 기본 6개 의도(384.1KB)로 초기화했습니다.",
                )
            }
        }
    }

    /**
     * 사용자 직접 교정(오답 수정).
     * 학생이 잘못 판단한 발화를 사용자가 고른 정답 의도([targetLabel])로 즉시 Row-SGD 학습시키고,
     * grown_model.ikm2에 영구 저장한 뒤 같은 발화를 재판별해 로그·최신 카드·의도 목록·성장 그래프에 반영한다.
     *
     * @param entryId 교정할 사이클 로그 id (latestCycle과 같은 id면 최신 카드도 갱신됨)
     * @param utterance 교정할 발화(로그에 기록된 문장)
     * @param targetLabel 정답 의도 라벨 (기존 의도 또는 새 라벨)
     * @param newTitle 새 의도일 때 표시할 한국어 이름(비어 있으면 교사 지식/라벨 사용)
     */
    fun correctPrediction(
        entryId: Int,
        utterance: String,
        targetLabel: String,
        newTitle: String = "",
    ) {
        val raw = targetLabel.trim()
        val sanitized = raw.uppercase()
            .replace(Regex("[^A-Z0-9_]+"), "_")
            .trim('_')
        // 영문 라벨이면 SNAKE_CASE로, 한글 등은 입력 그대로 라벨로 사용
        val clean = if (sanitized.isNotEmpty()) sanitized else raw.uppercase().replace(" ", "_")
        val text = utterance.trim()
        if (clean.isEmpty() || text.isEmpty()) return
        if (_uiState.value.isBusyStep) return

        val st0 = _uiState.value
        val entry = st0.logs.firstOrNull { it.id == entryId }
            ?: st0.latestCycle?.takeIf { it.id == entryId }
            ?: return
        val before = entry.studentBefore

        stopAutoLoop()

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusyStep = true,
                    statusBanner = "사용자 교정 학습 중: '${before.label}' → '$clean' …",
                )
            }
            try {
                val known = teacher.knowledgeFor(clean)
                val title = newTitle.trim().ifBlank {
                    known?.title?.takeIf { it.isNotBlank() }
                        ?: student.titles[clean]?.takeIf { it.isNotBlank() }
                        ?: clean
                }
                val description = known?.description?.takeIf { it.isNotBlank() }
                    ?: student.descriptions[clean]?.takeIf { it.isNotBlank() }
                    ?: "$title 의도 (사용자 교정)"
                val androidAction = known?.androidAction?.takeIf { it.isNotBlank() }
                    ?: student.androidActions[clean].orEmpty()
                // 교사 36기능 예문이 있으면 함께 주입(없으면 해당 발화만)
                val examples = (known?.examples ?: emptyList())
                    .filter { it.isNotBlank() && it != text }
                    .take(10)
                val wasKnown = clean in student.labels

                var report: AbsorbReport? = null
                val predAfter = withContext(Dispatchers.Default) {
                    report = student.absorbTeacherKnowledge(
                        label = clean,
                        seedText = text,
                        syntheticExamples = examples,
                        title = title,
                        description = description,
                        androidAction = androidAction,
                        epochs = 28,
                    )
                    student.saveV2(grownFile)
                    student.predict(text)
                }
                val rep = report

                val advice = TeacherAdvice(
                    action = if (wasKnown) "existing" else "new",
                    label = clean,
                    title = title,
                    description = description,
                    androidAction = androidAction.ifBlank { "Android.Action.$clean" },
                    reason = "사용자 직접 교정: 학생의 '${before.label}' 판단을 '$clean($title)'으로 정정 · " +
                        "해당 발화 + 교사 예문 ${rep?.examplesUsed ?: 1}문장 즉시 학습",
                    syntheticExamples = listOf(text) + examples,
                    confidence = 1.0f,
                    latencyMs = 0.0,
                    backendLabel = "사용자 직접 교정",
                )

                val corrected = entry.copy(
                    teacherAdvice = advice,
                    absorbReport = rep,
                    studentAfter = predAfter,
                    modelBytesAfter = student.modelBytesV1(),
                    totalClassesAfter = student.classes,
                )

                _uiState.update { st ->
                    val newTotal = st.totalSteps
                    val selfPct = if (newTotal > 0) (st.studentSoloCount * 100f / newTotal) else 0f
                    val point = GrowthPoint(
                        step = newTotal,
                        classes = student.classes,
                        modelKb = student.modelBytesV1() / 1024f,
                        selfSufficiencyPct = selfPct,
                    )
                    st.copy(
                        isBusyStep = false,
                        loopPhase = LoopPhase.VERIFIED,
                        studentClasses = student.classes,
                        studentBytesV1 = student.modelBytesV1(),
                        intents = student.getIntentList(),
                        logs = st.logs.map { if (it.id == entryId) corrected else it },
                        latestCycle = if (st.latestCycle?.id == entryId) corrected else st.latestCycle,
                        growthHistory = (st.growthHistory + point).takeLast(80),
                        correctionCount = st.correctionCount + 1,
                        statusBanner = "사용자 교정 완료: 기존 ${before.label} → $clean($title) · " +
                            "재판별 결과 ${predAfter.label} (${"%.1f".format(predAfter.confidence * 100f)}%" +
                            "${if (predAfter.abstained) ", 보류" else ""})",
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusyStep = false,
                        statusBanner = "교정 학습 오류: ${e.message}",
                    )
                }
            }
        }
    }

    private suspend fun executeOneCycle(manualText: String?) {
        _uiState.update { it.copy(isBusyStep = true) }
        try {
            // Stage 1: Questioner generates a realistic smartphone command (or user typed one)
            _uiState.update { it.copy(loopPhase = LoopPhase.QUESTIONING) }
            val generated: GeneratedQuestion? = if (manualText == null) {
                withContext(Dispatchers.Default) {
                    questioner.nextQuestion(
                        knownLabels = student.labels.toSet(),
                        preferUnlearned = _uiState.value.preferUnlearned,
                    )
                }
            } else null

            val utterance = manualText ?: generated!!.text
            val sourceTag = if (manualText == null) "질문자 (${generated!!.strategy})" else "사용자 직접 입력"

            // Stage 2: Student predicts & checks multi-signal abstention
            _uiState.update { it.copy(loopPhase = LoopPhase.STUDENT_JUDGING) }
            val predBefore = withContext(Dispatchers.Default) { student.predict(utterance) }

            var advice: TeacherAdvice? = null
            var absorb: AbsorbReport? = null
            var predAfter: StudentPrediction? = null

            // Escalate to Teacher if Student abstains OR (in Questioner mode, when Student misclassifies an unlearned domain)
            val isUnlearnedDomain = generated != null && generated.sourceDomain !in student.labels
            val shouldAskTeacher = predBefore.abstained || (isUnlearnedDomain && predBefore.label != generated?.sourceDomain)

            if (shouldAskTeacher) {
                // Stage 3: Consult active Teacher (On-device Phone Expert / Ollama / Cloud API)
                _uiState.update { it.copy(loopPhase = LoopPhase.TEACHER_CONSULTING) }
                val cfg = _uiState.value.teacherConfig
                advice = withContext(Dispatchers.IO) {
                    teacher.consult(utterance, student.descriptions.toMap(), cfg)
                }

                // Stage 4: Student dynamically expands class & absorbs Teacher's knowledge via Row-SGD
                _uiState.update { it.copy(loopPhase = LoopPhase.STUDENT_LEARNING) }
                val adv = advice
                absorb = withContext(Dispatchers.Default) {
                    val rep = student.absorbTeacherKnowledge(
                        label = adv.label,
                        seedText = utterance,
                        syntheticExamples = adv.syntheticExamples,
                        title = adv.title,
                        description = adv.description,
                        androidAction = adv.androidAction,
                        epochs = 28,
                    )
                    student.saveV2(grownFile)
                    rep
                }

                // Stage 5: Re-verify Student immediately after learning
                predAfter = withContext(Dispatchers.Default) { student.predict(utterance) }
            }

            cycleCounter += 1
            val newTotal = _uiState.value.totalSteps + 1
            val newSolo = _uiState.value.studentSoloCount + (if (advice == null) 1 else 0)
            val newTeacherCnt = _uiState.value.teacherConsultCount + (if (advice != null) 1 else 0)
            val selfPct = (newSolo * 100f) / newTotal.toFloat()

            val entry = CycleLogEntry(
                id = cycleCounter,
                source = sourceTag,
                question = utterance,
                questionDomainHint = generated?.sourceDomain,
                studentBefore = predBefore,
                teacherAdvice = advice,
                absorbReport = absorb,
                studentAfter = predAfter,
                modelBytesAfter = student.modelBytesV1(),
                totalClassesAfter = student.classes,
            )

            val nextPoint = GrowthPoint(
                step = newTotal,
                classes = student.classes,
                modelKb = student.modelBytesV1() / 1024f,
                selfSufficiencyPct = selfPct,
            )

            val banner = when {
                advice == null -> "학생 단독 판단: '${predBefore.label}' (${"%.1f".format(predBefore.confidence * 100f)}%, ${"%.2f".format(predBefore.latencyMs)}ms)"
                absorb?.createdNewClass == true -> "신규 의도 '${advice.label}(${advice.title})' 학습 완료! 용량 +64KB → ${"%.1f".format(student.modelBytesV1() / 1024f)}KB"
                else -> "기존 의도 '${advice.label}' 보강 학습 완료 → 재판단: ${predAfter?.label}"
            }

            _uiState.update { st ->
                st.copy(
                    isBusyStep = false,
                    loopPhase = LoopPhase.VERIFIED,
                    studentClasses = student.classes,
                    studentBytesV1 = student.modelBytesV1(),
                    totalSteps = newTotal,
                    studentSoloCount = newSolo,
                    teacherConsultCount = newTeacherCnt,
                    lastStudentMs = predBefore.latencyMs,
                    lastTeacherMs = advice?.latencyMs ?: st.lastTeacherMs,
                    latestCycle = entry,
                    intents = student.getIntentList(),
                    logs = (listOf(entry) + st.logs).take(60),
                    growthHistory = (st.growthHistory + nextPoint).takeLast(80),
                    statusBanner = banner,
                )
            }
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isBusyStep = false,
                    loopPhase = LoopPhase.IDLE,
                    statusBanner = "실행 오류: ${e.message}",
                )
            }
        }
    }
}
