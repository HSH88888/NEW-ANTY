package com.newanty.intentanalyzer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newanty.intentanalyzer.engine.IntentInfo
import com.newanty.intentanalyzer.engine.TeacherBackend
import com.newanty.intentanalyzer.engine.TeacherConfig

private val BgDark = Color(0xFF0A0F1A)
private val FrameDark = Color(0xFF0B1322)
private val CardDark = Color(0xFF131B2E)
private val CardAlt = Color(0xFF1A2540)
private val BorderDark = Color(0xFF283757)
private val AccentBlue = Color(0xFF4F8CFF)
private val AccentGreen = Color(0xFF22C55E)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentPurple = Color(0xFFA855F7)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentRed = Color(0xFFF87171)
private val TextPrimary = Color(0xFFEAF0FC)
private val TextMuted = Color(0xFF93A5C6)

/** 펼친 화면(4:3 콕핏) 전환 기준 폭 */
private val FoldBreakpoint = 600.dp
private val CockpitAspect = 4f / 3f

class MainActivity : ComponentActivity() {
    private val vm: AnalyzerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = AccentBlue,
                    onPrimary = Color.White,
                    primaryContainer = AccentBlue,
                    onPrimaryContainer = Color.White,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary,
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
                    IntentAnalyzerScreen(vm)
                }
            }
        }
    }
}

@Composable
fun IntentAnalyzerScreen(vm: AnalyzerViewModel) {
    val state by vm.uiState.collectAsState()
    var manualInput by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showTeacherDialog by remember { mutableStateOf(false) }
    var correctingEntry by remember { mutableStateOf<CycleLogEntry?>(null) }

    val submitManual: (String) -> Unit = { text ->
        if (text.isNotBlank()) {
            vm.testManualUtterance(text)
            manualInput = ""
        }
    }
    val openCorrection: (CycleLogEntry) -> Unit = { entry -> correctingEntry = entry }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        if (!state.isReady) {
            LoadingScreen(state)
        } else if (maxWidth >= FoldBreakpoint && maxHeight >= 460.dp) {
            // ── 갤럭시 Z 폴드 펼친 화면: 4:3 비율 2컬럼 콕핏 대시보드 ──
            val availableW = maxWidth
            val availableH = maxHeight
            val frameRatio = availableW.value / availableH.value
            val frameW = if (frameRatio >= CockpitAspect) availableH * CockpitAspect else availableW
            val frameH = if (frameRatio >= CockpitAspect) availableH else availableW / CockpitAspect

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .width(frameW)
                        .height(frameH)
                        .clip(RoundedCornerShape(20.dp))
                        .background(FrameDark)
                        .border(1.dp, BorderDark, RoundedCornerShape(20.dp))
                        .padding(10.dp),
                ) {
                    CockpitTopBar(
                        state = state,
                        onToggleAuto = { vm.toggleAutoLoop() },
                        onSingleStep = { vm.runSingleQuestionerStep() },
                        onReset = { vm.resetStudentToBase() },
                        onShowTeacher = { showTeacherDialog = true },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        // ── 왼쪽 패널 (~48%): 파이프라인 · 직접 입력 · 최신 사이클 상세 ──
                        Column(
                            modifier = Modifier
                                .weight(0.48f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PipelineCard(state)
                            ManualTestCard(
                                input = manualInput,
                                onInputChange = { manualInput = it },
                                onSubmit = { submitManual(manualInput) },
                                state = state,
                                compact = true,
                            )
                            LatestCycleCard(
                                cycle = state.latestCycle,
                                caption = "최신 사이클 상세",
                                onCorrect = openCorrection,
                                compact = false,
                                modifier = Modifier.weight(1f),
                                fillHeight = true,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        // ── 오른쪽 패널 (~52%): 성장 그래프 · 의도 목록 · 실행 로그 ──
                        Column(
                            modifier = Modifier
                                .weight(0.52f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GrowthCard(state = state, compact = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                IntentsPane(
                                    intents = state.intents,
                                    modifier = Modifier.weight(1f),
                                )
                                LogsPane(
                                    logs = state.logs,
                                    onCorrect = openCorrection,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // ── 접힌 커버 화면: 기존 단일 컬럼·탭 UI ──
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(Modifier.height(6.dp))
                    PhoneHeader(state, onShowTeacher = { showTeacherDialog = true })
                }
                item { StatusBannerCard(state) }
                item { KpiGrid(state) }
                item { PipelineCard(state) }
                item {
                    ControlsCard(
                        state = state,
                        onToggleAuto = { vm.toggleAutoLoop() },
                        onSingleStep = { vm.runSingleQuestionerStep() },
                        onReset = { vm.resetStudentToBase() },
                        onPreferUnlearned = { vm.setPreferUnlearned(it) },
                        onStepDelay = { vm.setStepDelay(it) },
                    )
                }
                item {
                    LatestCycleCard(
                        cycle = state.latestCycle,
                        caption = "실시간 3단계 순환 흐름 (${state.loopPhase.label})",
                        onCorrect = openCorrection,
                        compact = true,
                    )
                }
                item {
                    ManualTestCard(
                        input = manualInput,
                        onInputChange = { manualInput = it },
                        onSubmit = { submitManual(manualInput) },
                        state = state,
                        compact = false,
                    )
                }
                item { GrowthCard(state = state, compact = false) }

                item {
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = CardDark,
                        contentColor = AccentBlue,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)),
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("순환 로그 (${state.logs.size})", fontSize = 12.5.sp) },
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("학생 의도 목록 (${state.intents.size})", fontSize = 12.5.sp) },
                        )
                    }
                }
                if (selectedTab == 0) {
                    items(state.logs, key = { it.id }) { log ->
                        LogEntryCard(log = log, onCorrect = openCorrection)
                    }
                } else {
                    items(state.intents, key = { it.label }) { intent ->
                        IntentItemCard(intent)
                    }
                }
                item { Spacer(Modifier.height(36.dp)) }
            }
        }
    }

    if (showTeacherDialog) {
        TeacherConfigDialog(
            current = state.teacherConfig,
            onDismiss = { showTeacherDialog = false },
            onSave = {
                vm.updateTeacherConfig(it)
                showTeacherDialog = false
            },
        )
    }

    correctingEntry?.let { entry ->
        CorrectionDialog(
            entry = entry,
            state = state,
            onDismiss = { correctingEntry = null },
            onConfirm = { label, title ->
                vm.correctPrediction(
                    entryId = entry.id,
                    utterance = entry.question,
                    targetLabel = label,
                    newTitle = title,
                )
                correctingEntry = null
            },
        )
    }
}

// ───────────────────────────── 공통 부품 ─────────────────────────────

@Composable
private fun LoadingScreen(state: AnalyzerUiState) {
    Box(
        modifier = Modifier.fillMaxSize().background(BgDark),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
            CircularProgressIndicator(color = AccentBlue)
            Spacer(Modifier.height(16.dp))
            Text("NEW-ANTY 의도 분석기", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text(state.loadingMessage, fontSize = 13.sp, color = TextMuted)
        }
    }
}

private fun studentSelfPct(state: AnalyzerUiState): Float =
    if (state.totalSteps > 0) state.studentSoloCount * 100f / state.totalSteps else 0f

private fun discoveredCount(state: AnalyzerUiState): Int =
    state.intents.count { it.origin != "base" }

private fun modelSizeLabel(bytes: Int): String {
    val kb = bytes / 1024f
    return if (kb >= 1024f) "%.2fMB".format(kb / 1024f) else "%.0fKB".format(kb)
}

/** 상단 통합 바: 제목 + 3에이전트 요약 배지 + 실행 컨트롤 (펼친 화면) */
@Composable
private fun CockpitTopBar(
    state: AnalyzerUiState,
    onToggleAuto: () -> Unit,
    onSingleStep: () -> Unit,
    onReset: () -> Unit,
    onShowTeacher: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        // 1행: 앱 제목 + 실행 컨트롤
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "의도 분석기 · NEW-ANTY",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "질문자 ${modelSizeLabel(state.questionerBytes)} → 학생 ${modelSizeLabel(state.studentBytesV1)} → 교사 ${modelSizeLabel(state.teacherModelBytes)} · 3단계 자가 개선",
                    fontSize = 10.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            CompactButton(
                text = if (state.isAutoRunning) "⏸ 멈춤" else "▶ 자동 순환",
                onClick = onToggleAuto,
                container = if (state.isAutoRunning) AccentAmber else AccentBlue,
                filled = true,
            )
            Spacer(Modifier.width(6.dp))
            CompactButton(
                text = "⏭ 1회 실행",
                onClick = onSingleStep,
                enabled = !state.isAutoRunning && !state.isBusyStep,
            )
            Spacer(Modifier.width(6.dp))
            CompactButton(text = "초기화", onClick = onReset)
            Spacer(Modifier.width(6.dp))
            CompactButton(
                text = "교사 LLM 변경 · ${state.teacherConfig.backend.displayName.substringBefore(" (")}",
                onClick = onShowTeacher,
                textColor = AccentCyan,
            )
        }
        Spacer(Modifier.height(7.dp))
        // 2행: 3에이전트 요약 배지 + 상태 배너
        Row(verticalAlignment = Alignment.CenterVertically) {
            SummaryBadge("보유 의도", "${state.studentClasses}개 (+${discoveredCount(state)})", AccentBlue)
            Spacer(Modifier.width(6.dp))
            SummaryBadge("모델 용량", modelSizeLabel(state.studentBytesV1), AccentPurple)
            Spacer(Modifier.width(6.dp))
            SummaryBadge("학생 추론", "%.2f ms".format(state.lastStudentMs), AccentAmber)
            Spacer(Modifier.width(6.dp))
            SummaryBadge("자립률", "%.1f%%".format(studentSelfPct(state)), AccentGreen)
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (state.isAutoRunning) AccentGreen else AccentCyan)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                state.statusBanner,
                fontSize = 11.sp,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SummaryBadge(label: String, value: String, accent: Color) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CardAlt)
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, fontSize = 9.sp, color = TextMuted)
        Text(value, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = accent)
    }
}

@Composable
private fun CompactButton(
    text: String,
    onClick: () -> Unit,
    filled: Boolean = false,
    container: Color = AccentBlue,
    textColor: Color = TextPrimary,
    enabled: Boolean = true,
) {
    if (filled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(9.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = container,
                contentColor = Color.White,
                disabledContainerColor = CardAlt,
                disabledContentColor = TextMuted,
            ),
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
            modifier = Modifier.height(31.dp),
        ) {
            Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(9.dp),
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
            modifier = Modifier.height(31.dp),
        ) {
            Text(
                text,
                fontSize = 11.5.sp,
                color = if (enabled) textColor else TextMuted,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/** 5단계 자가 개선 파이프라인 상태 표시 */
@Composable
private fun PipelineCard(state: AnalyzerUiState) {
    val activeStage = when (state.loopPhase) {
        LoopPhase.QUESTIONING -> 0
        LoopPhase.STUDENT_JUDGING -> 1
        LoopPhase.TEACHER_CONSULTING -> 2
        LoopPhase.STUDENT_LEARNING -> 3
        LoopPhase.VERIFIED -> 4
        LoopPhase.IDLE -> if (state.latestCycle != null) 4 else -1
    }
    val stages = listOf(
        "① 질문자" to (AccentCyan to "출제"),
        "② 학생" to (AccentGreen to "판단"),
        "③ 교사" to (AccentPurple to "분석"),
        "④ 가중치" to (AccentBlue to "학습"),
        "⑤ 검증" to (AccentAmber to "재판별"),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("5단계 자가 개선 파이프라인", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text(
                state.loopPhase.label,
                fontSize = 10.5.sp,
                color = if (state.isAutoRunning) AccentGreen else TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(7.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            stages.forEachIndexed { index, (name, colorAndVerb) ->
                val (color, verb) = colorAndVerb
                val isActive = index == activeStage
                val isDone = activeStage >= 0 && index < activeStage
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (isActive) color.copy(alpha = 0.22f) else CardAlt)
                        .border(
                            1.dp,
                            if (isActive) color else if (isDone) color.copy(alpha = 0.35f) else BorderDark,
                            RoundedCornerShape(9.dp),
                        )
                        .padding(vertical = 5.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        name,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            isActive -> color
                            isDone -> color.copy(alpha = 0.85f)
                            else -> TextMuted
                        },
                        maxLines = 1,
                    )
                    Text(
                        verb,
                        fontSize = 8.5.sp,
                        color = if (isActive) TextPrimary else TextMuted,
                        maxLines = 1,
                    )
                }
                if (index < stages.lastIndex) {
                    Text("›", fontSize = 11.sp, color = TextMuted, modifier = Modifier.padding(horizontal = 2.dp))
                }
            }
        }
    }
}

/** 직접 문장 입력 + 빠른 테스트 버튼 */
@Composable
private fun ManualTestCard(
    input: String,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    state: AnalyzerUiState,
    compact: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(if (compact) 10.dp else 14.dp),
    ) {
        Text(
            if (compact) "직접 문장 입력 · 빠른 테스트" else "직접 스마트폰 명령 테스트",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = TextPrimary,
        )
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = { Text("예: 볼륨을 높여줘, 손전등 켜줘", fontSize = 12.sp, color = TextMuted) },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = TextPrimary),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentBlue,
                    unfocusedBorderColor = BorderDark,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                ),
            )
            Button(
                onClick = onSubmit,
                enabled = !state.isBusyStep,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentBlue,
                    contentColor = Color.White,
                    disabledContainerColor = CardAlt,
                    disabledContentColor = TextMuted,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(40.dp),
            ) {
                Text("분석", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "볼륨을 높여줘",
                "손전등 켜줘",
                "블루투스 연결해줘",
                "비행기 모드 켜줘",
                "화면 캡처해줘",
                "엄마한테 전화해줘",
            ).forEach { sample ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CardAlt)
                        .border(1.dp, BorderDark, RoundedCornerShape(999.dp))
                        .clickable { onInputChange(sample) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(sample, fontSize = 10.5.sp, color = TextMuted, maxLines = 1)
                }
            }
        }
    }
}

/** 최신 사이클 상세 카드 (입력 발화 · 학생 1차 판단 · 교사 분석 · 학습 후 재판단) + [오답 수정] */
@Composable
private fun LatestCycleCard(
    cycle: CycleLogEntry?,
    caption: String,
    onCorrect: (CycleLogEntry) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(if (compact) 11.dp else 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(caption, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            if (cycle != null) {
                OutlinedButton(
                    onClick = { onCorrect(cycle) },
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("✎ 오답 수정", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AccentAmber)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            cycle == null -> Text(
                "아직 실행된 순환이 없습니다. '▶ 자동 순환' 또는 위 입력창으로 명령을 넣으면 질문자 → 학생 판단/보류 → 교사 지식 주입 → 가중치 갱신이 여기에 실시간으로 표시됩니다. 학생이 잘못 고르면 [오답 수정]으로 바로잡을 수 있습니다.",
                fontSize = 11.5.sp,
                color = TextMuted,
                lineHeight = 16.sp,
            )

            fillHeight -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                CycleDetailStages(cycle)
            }

            else -> CycleDetailStages(cycle)
        }
    }
}

/** 최신 사이클 상세 본문: ① 질문자 → ② 학생 1차 판단/보류 → ③ 교사 → ④ 학습 → ⑤ 재판별 */
@Composable
private fun CycleDetailStages(cycle: CycleLogEntry) {
    // ① 질문자
    StageBox(
        stepTag = "① 질문자 (${cycle.source})",
        tagColor = AccentCyan,
        headline = "\"${cycle.question}\"",
        detail = cycle.questionDomainHint?.let { "질문자 출제 도메인: $it" } ?: "사용자 직접 테스트 입력",
    )
    Spacer(Modifier.height(6.dp))

    // ② 학생 1차 판단 / 보류
    val sb = cycle.studentBefore
    StageBox(
        stepTag = if (sb.abstained) "② 학생 모델 · 판단 보류 (ABSTAIN)" else "② 학생 모델 · 1차 판단",
        tagColor = if (sb.abstained) AccentAmber else AccentGreen,
        headline = "${sb.label} · 확신도 ${"%.1f".format(sb.confidence * 100f)}% (${"%.2f".format(sb.latencyMs)}ms)",
        detail = buildString {
            append("로짓 ${"%.2f".format(sb.top1Score)} · 마진 ${"%.2f".format(sb.margin)} · 활성특징 ${"%.1f".format(sb.activeRatio * 100f)}%")
            if (sb.abstainReasons.isNotEmpty()) append("\n보류 사유: ${sb.abstainReasons.joinToString(", ")}")
            if (sb.top3.isNotEmpty()) {
                append("\n상위 3: " + sb.top3.joinToString(" / ") { "${it.first} ${"%.0f".format(it.second * 100f)}%" })
            }
        },
    )

    // ③ 교사 분석 → ④ 학습 → ⑤ 재판별
    if (cycle.teacherAdvice != null && cycle.absorbReport != null) {
        Spacer(Modifier.height(6.dp))
        val ta = cycle.teacherAdvice
        val ab = cycle.absorbReport
        val sa = cycle.studentAfter
        val isUserFix = ta.backendLabel == "사용자 직접 교정"
        StageBox(
            stepTag = "③ 교사 (${ta.backendLabel}) → ④ 학생 자가 학습",
            tagColor = if (isUserFix) AccentAmber else AccentPurple,
            headline = "${ta.label} (${ta.title}) · " +
                if (ab.createdNewClass) "신규 의도 생성 (+64KB)" else "기존 의도 보강",
            detail = buildString {
                append("스마트폰 기능: ${ta.description} [${ta.androidAction}]\n")
                append("주입 발화 ${ab.examplesUsed}문장: ${ta.syntheticExamples.take(2).joinToString(" / ")}\n")
                append("갱신 버킷 ${ab.changedBuckets}개 · 모델 ${"%.1f".format(ab.modelBytesV1 / 1024f)}KB (${ab.totalClasses}의도)")
                if (sa != null) {
                    append("\n✔ 학습 직후 재판단: ${sa.label} (${"%.1f".format(sa.confidence * 100f)}%, 보류=${if (sa.abstained) "예" else "아니오"})")
                }
            },
        )
    } else {
        Spacer(Modifier.height(6.dp))
        Text(
            "학생이 단독으로 확정했습니다(교사 호출 없음). 판단이 틀렸다면 위 [오답 수정]으로 정답 의도를 지정하세요.",
            fontSize = 11.sp,
            color = TextMuted,
            lineHeight = 15.sp,
        )
    }
}

/** 성장 그래프 카드 */
@Composable
private fun GrowthCard(state: AnalyzerUiState, compact: Boolean) {
    val progressTo1Mb = (state.studentBytesV1 / (1024f * 1024f)).coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(if (compact) 10.dp else 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("실시간 성장 그래프", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text(
                "${state.studentClasses}의도 · ${modelSizeLabel(state.studentBytesV1)} · 자립률 ${"%.1f".format(studentSelfPct(state))}%",
                fontSize = 10.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        GrowthChart(points = state.growthHistory, heightDp = if (compact) 104 else 130)
        Spacer(Modifier.height(5.dp))
        LinearProgressIndicator(
            progress = { progressTo1Mb },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
            color = if (state.studentBytesV1 >= 1024 * 1024) AccentPurple else AccentBlue,
            trackColor = CardAlt,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            "학생 모델 ${"%.1f".format(state.studentBytesV1 / 1024f)}KB (1MB 대비 ${"%.1f".format(progressTo1Mb * 100f)}%) · 파랑=용량(KB), 초록=자립률(%)",
            fontSize = 10.sp,
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 보유 의도 목록 패널 (펼친 화면 오른쪽 하단) */
@Composable
private fun IntentsPane(intents: List<IntentInfo>, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("보유 의도", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.width(6.dp))
            Text(
                "기본 6 + 자가확장 ${intents.count { it.origin != "base" }} / ${intents.size}",
                fontSize = 9.5.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        // 새로 학습된 의도를 먼저 보여 주고, 그 뒤에 기존 6개 의도를 둔다
        val ordered = remember(intents) {
            intents.sortedBy { if (it.origin == "base") 1 else 0 }
        }
        val listState = rememberLazyListState()
        // 새 의도가 학습되면 방금 배운 의도가 바로 보이도록 맨 위로 올린다
        LaunchedEffect(intents.size) {
            if (intents.isNotEmpty()) listState.scrollToItem(0)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(ordered, key = { it.label }) { intent ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (intent.origin == "base") CardAlt else AccentPurple.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${intent.label} · ${intent.title}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            intent.androidAction,
                            fontSize = 9.sp,
                            color = if (intent.origin == "base") AccentBlue else AccentCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text("${intent.replayCount}", fontSize = 9.5.sp, color = TextMuted)
                }
            }
            if (intents.isEmpty()) {
                item { Text("의도 목록을 불러오는 중…", fontSize = 11.sp, color = TextMuted) }
            }
        }
    }
}

/** 최근 실행 로그 패널 (펼친 화면 오른쪽 하단, 각 항목에 [수정]) */
@Composable
private fun LogsPane(logs: List<CycleLogEntry>, onCorrect: (CycleLogEntry) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("최근 실행 로그", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text("${logs.size}건", fontSize = 9.5.sp, color = TextMuted)
        }
        Spacer(Modifier.height(6.dp))
        val logListState = rememberLazyListState()
        LaunchedEffect(logs.firstOrNull()?.id) {
            if (logs.isNotEmpty()) logListState.scrollToItem(0)
        }
        LazyColumn(
            state = logListState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(logs, key = { it.id }) { log ->
                LogRow(log = log, onCorrect = onCorrect)
            }
            if (logs.isEmpty()) {
                item { Text("아직 실행 로그가 없습니다.", fontSize = 11.sp, color = TextMuted) }
            }
        }
    }
}

@Composable
private fun LogRow(log: CycleLogEntry, onCorrect: (CycleLogEntry) -> Unit) {
    val taught = log.teacherAdvice != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(CardAlt)
            .border(1.dp, if (taught) AccentPurple.copy(alpha = 0.4f) else BorderDark, RoundedCornerShape(9.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "#${log.id}",
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (taught) AccentPurple else AccentGreen,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                if (taught) "교사 학습" else "학생 단독",
                fontSize = 9.sp,
                color = TextMuted,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "✎ 수정",
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = AccentAmber,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onCorrect(log) }
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        Text(
            "\"${log.question}\"",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val detail = if (taught) {
            val ta = log.teacherAdvice!!
            "학생 ${log.studentBefore.label} → ${ta.label} · 재판별 ${log.studentAfter?.label ?: "-"}"
        } else {
            "확정 ${log.studentBefore.label} (${"%.0f".format(log.studentBefore.confidence * 100f)}%, ${"%.2f".format(log.studentBefore.latencyMs)}ms)"
        }
        Text(detail, fontSize = 9.5.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────── 접힌 화면(폰) 전용 부품 ─────────────────────────

@Composable
private fun PhoneHeader(state: AnalyzerUiState, onShowTeacher: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "의도 분석기 · NEW-ANTY",
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary,
            )
            Text(
                "질문자(%s) → 학생(%s) → 교사(%s) 3단계 자가 개선".format(
                    modelSizeLabel(state.questionerBytes),
                    modelSizeLabel(state.studentBytesV1),
                    modelSizeLabel(state.teacherModelBytes),
                ),
                fontSize = 11.5.sp,
                color = TextMuted,
            )
        }
        OutlinedButton(
            onClick = onShowTeacher,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.height(36.dp),
        ) {
            Text("교사 LLM 변경", fontSize = 12.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun StatusBannerCard(state: AnalyzerUiState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardAlt)
            .border(1.dp, BorderDark, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (state.isAutoRunning) AccentGreen else AccentCyan)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "현재 교사: ${state.teacherConfig.backend.displayName}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AccentCyan,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(state.statusBanner, fontSize = 12.sp, color = TextPrimary)
        }
    }
}

@Composable
private fun KpiGrid(state: AnalyzerUiState) {
    val kb = state.studentBytesV1 / 1024f
    val mb = kb / 1024f
    val discovered = discoveredCount(state)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            KpiCard(
                title = "학생 의도 수",
                value = "${state.studentClasses}개",
                sub = "기본 6 + 자가확장 ${discovered}개 / ${state.teacherFunctionCount}",
                accent = AccentBlue,
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Student 모델 용량",
                value = if (mb >= 1.0f) "%.2f MB".format(mb) else "%.1f KB".format(kb),
                sub = "의도 +1개당 +64KB (${"%.0f".format(mb * 100)}% of 1MB)",
                accent = if (mb >= 1.0f) AccentPurple else AccentCyan,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            KpiCard(
                title = "학생 자립 처리율",
                value = "${"%.1f".format(studentSelfPct(state))}%",
                sub = "단독 ${state.studentSoloCount}회 · 교사위임 ${state.teacherConsultCount}회 · 사용자교정 ${state.correctionCount}회",
                accent = AccentGreen,
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "추론 속도 (학생 / 교사)",
                value = "${"%.2f".format(state.lastStudentMs)} ms",
                sub = "교사 마지막 응답 ${"%.1f".format(state.lastTeacherMs)} ms",
                accent = AccentAmber,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlsCard(
    state: AnalyzerUiState,
    onToggleAuto: () -> Unit,
    onSingleStep: () -> Unit,
    onReset: () -> Unit,
    onPreferUnlearned: (Boolean) -> Unit,
    onStepDelay: (Long) -> Unit,
) {
    SectionCard(title = "3단계 자가 개선 자동 순환 제어") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onToggleAuto,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isAutoRunning) AccentAmber else AccentBlue
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1.3f),
            ) {
                Text(
                    if (state.isAutoRunning) "⏸ 일시정지" else "▶ 자동 순환",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                )
            }
            OutlinedButton(
                onClick = onSingleStep,
                enabled = !state.isAutoRunning && !state.isBusyStep,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(0.9f),
            ) {
                Text("⏭ 1스텝", fontSize = 12.5.sp, color = TextPrimary)
            }
            OutlinedButton(
                onClick = onReset,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("초기화", fontSize = 12.sp, color = TextMuted)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = state.preferUnlearned,
                onClick = { onPreferUnlearned(true) },
                label = { Text("미학습 기능 우선", fontSize = 11.5.sp) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentBlue.copy(alpha = 0.25f)),
            )
            FilterChip(
                selected = !state.preferUnlearned,
                onClick = { onPreferUnlearned(false) },
                label = { Text("36기능 랜덤", fontSize = 11.5.sp) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentBlue.copy(alpha = 0.25f)),
            )
            Spacer(Modifier.width(4.dp))
            listOf(1800L to "느리게", 1000L to "보통", 300L to "빠르게").forEach { (ms, lbl) ->
                FilterChip(
                    selected = state.stepDelayMs == ms,
                    onClick = { onStepDelay(ms) },
                    label = { Text(lbl, fontSize = 11.5.sp) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentPurple.copy(alpha = 0.28f)),
                )
            }
        }
    }
}

@Composable
private fun KpiCard(title: String, value: String, sub: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(12.dp),
    ) {
        Text(title, fontSize = 11.sp, color = TextMuted)
        Spacer(Modifier.height(3.dp))
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = accent)
        Spacer(Modifier.height(2.dp))
        Text(sub, fontSize = 10.5.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun StageBox(stepTag: String, tagColor: Color, headline: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardAlt)
            .border(1.dp, tagColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(stepTag, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = tagColor)
        Spacer(Modifier.height(1.dp))
        Text(headline, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(1.dp))
        Text(detail, fontSize = 10.5.sp, color = TextMuted, lineHeight = 14.sp)
    }
}

@Composable
private fun GrowthChart(points: List<GrowthPoint>, heightDp: Int) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(BgDark)
            .padding(8.dp),
    ) {
        val w = size.width
        val h = size.height
        val maxKb = maxOf(1150f, (points.maxOfOrNull { it.modelKb } ?: 1024f) * 1.1f)

        // 1MB (1024 KB) dashed reference line
        val y1Mb = h - (1024f / maxKb) * h
        drawLine(
            color = AccentAmber.copy(alpha = 0.65f),
            start = Offset(0f, y1Mb),
            end = Offset(w, y1Mb),
            strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
        )

        if (points.size < 2) return@Canvas

        val kbPath = Path()
        val selfPath = Path()
        points.forEachIndexed { i, pt ->
            val x = (i.toFloat() / (points.size - 1).toFloat()) * w
            val yKb = h - (pt.modelKb / maxKb) * h
            val ySelf = h - (pt.selfSufficiencyPct / 100f) * h
            if (i == 0) {
                kbPath.moveTo(x, yKb)
                selfPath.moveTo(x, ySelf)
            } else {
                kbPath.lineTo(x, yKb)
                selfPath.lineTo(x, ySelf)
            }
        }
        drawPath(kbPath, color = AccentBlue, style = Stroke(width = 5f))
        drawPath(selfPath, color = AccentGreen, style = Stroke(width = 4f))
    }
}

@Composable
private fun LogEntryCard(log: CycleLogEntry, onCorrect: (CycleLogEntry) -> Unit) {
    val taught = log.teacherAdvice != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardDark)
            .border(1.dp, if (taught) AccentPurple.copy(alpha = 0.45f) else BorderDark, RoundedCornerShape(12.dp))
            .padding(11.dp),
    ) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "#${log.id} · ${if (taught) "보류 → 교사 학습" else "학생 단독 판단"}",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (taught) AccentPurple else AccentGreen,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${log.totalClassesAfter}의도 · ${"%.1f".format(log.modelBytesAfter / 1024f)}KB",
                    fontSize = 11.sp,
                    color = TextMuted,
                )
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { onCorrect(log) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Text("✎ 오답 수정", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AccentAmber)
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text("\"${log.question}\"", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(2.dp))
        val detail = if (taught) {
            val ta = log.teacherAdvice!!
            "학생(${log.studentBefore.label}) → ${ta.label}(${ta.title}) · 재판별 ${log.studentAfter?.label ?: "-"}"
        } else {
            "확정: ${log.studentBefore.label} (${"%.1f".format(log.studentBefore.confidence * 100f)}%, ${"%.2f".format(log.studentBefore.latencyMs)}ms)"
        }
        Text(detail, fontSize = 11.5.sp, color = TextMuted)
    }
}

@Composable
private fun IntentItemCard(info: IntentInfo) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardDark)
            .border(1.dp, BorderDark, RoundedCornerShape(12.dp))
            .padding(11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(info.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (info.origin == "base") "기본" else "자가확장",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (info.origin == "base") AccentBlue else AccentPurple,
                )
            }
            Text("${info.title} — ${info.description}", fontSize = 11.5.sp, color = TextMuted)
            if (info.androidAction.isNotBlank()) {
                Text("Android: ${info.androidAction}", fontSize = 10.5.sp, color = AccentCyan)
            }
        }
        Text("${info.replayCount}건", fontSize = 11.5.sp, color = TextMuted)
    }
}

// ───────────────────────── 오답 수정 다이얼로그 ─────────────────────────

private data class CorrectionCandidate(
    val label: String,
    val title: String,
    val detail: String,
    val badge: String,
    val badgeColor: Color,
    val isCurrent: Boolean,
)

@Composable
private fun CorrectionDialog(
    entry: CycleLogEntry,
    state: AnalyzerUiState,
    onDismiss: () -> Unit,
    onConfirm: (label: String, title: String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedLabel by remember { mutableStateOf<String?>(null) }
    var selectedTitle by remember { mutableStateOf("") }
    var customLabel by remember { mutableStateOf("") }
    var customTitle by remember { mutableStateOf("") }

    val current = entry.studentBefore
    val candidates = remember(entry.id, state.intents, state.teacherFunctions) {
        val list = mutableListOf<CorrectionCandidate>()
        state.intents.forEach { it ->
            list.add(
                CorrectionCandidate(
                    label = it.label,
                    title = it.title,
                    detail = it.description.ifBlank { it.androidAction },
                    badge = if (it.origin == "base") "기본 의도" else "자가확장",
                    badgeColor = if (it.origin == "base") AccentBlue else AccentPurple,
                    isCurrent = it.label == current.label,
                )
            )
        }
        state.teacherFunctions.forEach { f ->
            if (list.none { it.label == f.label }) {
                list.add(
                    CorrectionCandidate(
                        label = f.label,
                        title = f.title,
                        detail = f.description.ifBlank { f.androidAction },
                        badge = "교사 36기능",
                        badgeColor = AccentCyan,
                        isCurrent = false,
                    )
                )
            }
        }
        list
    }
    val filtered = remember(query, candidates) {
        val q = query.trim()
        if (q.isEmpty()) candidates
        else candidates.filter {
            it.label.contains(q, ignoreCase = true) ||
                it.title.contains(q, ignoreCase = true) ||
                it.detail.contains(q, ignoreCase = true)
        }
    }
    val canConfirm = customLabel.isNotBlank() || selectedLabel != null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.93f)
                .fillMaxHeight(0.9f)
                .clip(RoundedCornerShape(20.dp))
                .border(1.dp, BorderDark, RoundedCornerShape(20.dp))
                .imePadding(),
            color = CardDark,
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("오답 수정 · 사용자 직접 개입", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                        Text(
                            "학생의 잘못된 판단을 정답 의도로 학습시킵니다 (즉시 Row-SGD 학습 → 재판별 → 영구 저장)",
                            fontSize = 10.5.sp,
                            color = TextMuted,
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("✕", fontSize = 16.sp, color = TextMuted) }
                }
                Spacer(Modifier.height(10.dp))

                // 교정 대상 발화 + 현재 학생 판단
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardAlt)
                        .border(1.dp, AccentAmber.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        .padding(11.dp),
                ) {
                    Text(
                        "\"${entry.question}\"",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "현재 학생 판단: ${current.label} · 확신도 ${"%.1f".format(current.confidence * 100f)}%" +
                            (if (current.abstained) " · 보류(${current.abstainReasons.joinToString(", ")})" else ""),
                        fontSize = 11.sp,
                        color = AccentRed,
                    )
                    if (current.top3.isNotEmpty()) {
                        Text(
                            "상위 후보: " + current.top3.joinToString(" / ") { "${it.first} ${"%.0f".format(it.second * 100f)}%" },
                            fontSize = 10.sp,
                            color = TextMuted,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("의도 검색 — 전화, 볼륨, 손전등, 블루투스…", fontSize = 12.sp, color = TextMuted) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = TextPrimary),
                    modifier = Modifier.fillMaxWidth().testTag("correction_search"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = BorderDark,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                    ),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "정답 의도 선택 · 후보 ${filtered.size}개 (보유 의도 ${state.intents.size}개 + 교사 36기능 중 중복 제외)",
                    fontSize = 10.5.sp,
                    color = TextMuted,
                )
                Spacer(Modifier.height(5.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(BgDark)
                        .border(1.dp, BorderDark, RoundedCornerShape(12.dp)),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    contentPadding = PaddingValues(6.dp),
                ) {
                    items(filtered, key = { it.label }) { c ->
                        val selected = selectedLabel == c.label
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("correction_candidate_${c.label}")
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) AccentBlue.copy(alpha = 0.20f) else CardDark)
                                .border(
                                    1.dp,
                                    if (selected) AccentBlue else BorderDark,
                                    RoundedCornerShape(9.dp),
                                )
                                .clickable {
                                    selectedLabel = c.label
                                    selectedTitle = if (c.badge == "교사 36기능") c.title else ""
                                    customLabel = ""
                                    customTitle = ""
                                }
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, if (selected) AccentBlue else BorderDark, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(AccentBlue)
                                    )
                                }
                            }
                            Spacer(Modifier.width(9.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${c.label} · ${c.title}",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    c.detail,
                                    fontSize = 10.sp,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (c.isCurrent) {
                                Text(
                                    "현재 판단 ",
                                    fontSize = 9.5.sp,
                                    color = AccentRed,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                c.badge,
                                fontSize = 9.5.sp,
                                color = c.badgeColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(c.badgeColor.copy(alpha = 0.12f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                    if (filtered.isEmpty()) {
                        item { Text("검색 결과가 없습니다. 아래에서 새 의도를 직접 입력하세요.", fontSize = 11.sp, color = TextMuted, modifier = Modifier.padding(8.dp)) }
                    }
                }

                Spacer(Modifier.height(9.dp))
                HorizontalDivider(color = BorderDark)
                Spacer(Modifier.height(8.dp))
                Text("새 의도 직접 입력 (목록에 없을 때)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = customLabel,
                        onValueChange = {
                            customLabel = it
                            if (it.isNotBlank()) selectedLabel = null
                        },
                        placeholder = { Text("라벨 (예: FLASHLIGHT)", fontSize = 11.5.sp, color = TextMuted) },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp, color = TextPrimary),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentCyan,
                            unfocusedBorderColor = BorderDark,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                        ),
                    )
                    OutlinedTextField(
                        value = customTitle,
                        onValueChange = { customTitle = it },
                        placeholder = { Text("표시 이름 (선택)", fontSize = 11.5.sp, color = TextMuted) },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp, color = TextPrimary),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentCyan,
                            unfocusedBorderColor = BorderDark,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                        ),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            customLabel.isNotBlank() -> "선택: 새 의도 ${customLabel.uppercase()}" + (if (customTitle.isNotBlank()) " (${customTitle})" else "")
                            selectedLabel != null -> "선택: ${selectedLabel}"
                            else -> "정답 의도를 선택하거나 새 라벨을 입력하세요."
                        },
                        fontSize = 11.sp,
                        color = if (canConfirm) AccentGreen else TextMuted,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = onDismiss) { Text("취소", color = TextMuted) }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = {
                            if (customLabel.isNotBlank()) {
                                onConfirm(customLabel, customTitle)
                            } else {
                                selectedLabel?.let { onConfirm(it, selectedTitle) }
                            }
                        },
                        enabled = canConfirm && !state.isBusyStep,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("correction_confirm"),
                    ) {
                        Text("이 의도로 교정·학습", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

// ───────────────────────── 교사 LLM 변경 ─────────────────────────

@Composable
private fun TeacherConfigDialog(
    current: TeacherConfig,
    onDismiss: () -> Unit,
    onSave: (TeacherConfig) -> Unit,
) {
    var backend by remember { mutableStateOf(current.backend) }
    var ollamaUrl by remember { mutableStateOf(current.ollamaUrl) }
    var ollamaModel by remember { mutableStateOf(current.ollamaModel) }
    var apiUrl by remember { mutableStateOf(current.apiUrl) }
    var apiModel by remember { mutableStateOf(current.apiModel) }
    var apiKey by remember { mutableStateOf(current.apiKey) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardDark,
        title = { Text("실시간 교사 LLM 변경", fontWeight = FontWeight.Bold, color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TeacherBackend.entries.forEach { b ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { backend = b },
                    ) {
                        RadioButton(selected = backend == b, onClick = { backend = b })
                        Text(b.displayName, fontSize = 12.5.sp, color = TextPrimary)
                    }
                }
                HorizontalDivider(color = BorderDark)
                if (backend == TeacherBackend.OLLAMA_LOCAL) {
                    OutlinedTextField(
                        value = ollamaUrl,
                        onValueChange = { ollamaUrl = it },
                        label = { Text("Ollama URL (PC Wi-Fi IP)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = ollamaModel,
                        onValueChange = { ollamaModel = it },
                        label = { Text("모델명 (예: qwen2.5:1.5b, gemma3:1b)") },
                        singleLine = true,
                    )
                } else if (backend == TeacherBackend.OPENAI_COMPAT) {
                    OutlinedTextField(
                        value = apiUrl,
                        onValueChange = { apiUrl = it },
                        label = { Text("API Endpoint URL") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = apiModel,
                        onValueChange = { apiModel = it },
                        label = { Text("모델명 (예: gemini-2.5-flash)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key") },
                        singleLine = true,
                    )
                } else {
                    Text(
                        "인터넷 없이 스마트폰 내부에서 36개 스마트폰 기능 전문 교사 모델(9.4MB 가중치 + 기능 매뉴얼)로 즉시 동작합니다.",
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    TeacherConfig(
                        backend = backend,
                        ollamaUrl = ollamaUrl,
                        ollamaModel = ollamaModel,
                        apiUrl = apiUrl,
                        apiModel = apiModel,
                        apiKey = apiKey,
                    )
                )
            }) { Text("적용") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소", color = TextMuted) }
        },
    )
}
