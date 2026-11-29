package com.newanty.intentanalyzer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.newanty.intentanalyzer.engine.AbsorbReport
import com.newanty.intentanalyzer.engine.GeneratedQuestion
import com.newanty.intentanalyzer.engine.IntentInfo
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
