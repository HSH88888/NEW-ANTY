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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newanty.intentanalyzer.engine.IntentInfo
import com.newanty.intentanalyzer.engine.TeacherBackend
import com.newanty.intentanalyzer.engine.TeacherConfig

private val BgDark = Color(0xFF0A0F1A)
private val CardDark = Color(0xFF131B2E)
private val CardAlt = Color(0xFF1A2540)
private val BorderDark = Color(0xFF283757)
private val AccentBlue = Color(0xFF4F8CFF)
private val AccentGreen = Color(0xFF22C55E)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentPurple = Color(0xFFA855F7)
private val AccentCyan = Color(0xFF38BDF8)
private val TextPrimary = Color(0xFFEAF0FC)
private val TextMuted = Color(0xFF93A5C6)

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntentAnalyzerScreen(vm: AnalyzerViewModel) {
    val state by vm.uiState.collectAsState()
    var manualInput by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showTeacherDialog by remember { mutableStateOf(false) }

    if (!state.isReady) {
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
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Header + Real-time LLM Teacher Switcher
        item {
            Spacer(Modifier.height(6.dp))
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
                        "질문자(%.1fMB) → 학생(%.0fKB) → 교사(%.1fMB) 3단계 자가 개선".format(
                            state.questionerBytes / (1024f * 1024f),
                            state.studentBytesV1 / 1024f,
                            state.teacherModelBytes / (1024f * 1024f),
                        ),
                        fontSize = 11.5.sp,
                        color = TextMuted,
                    )
                }
                OutlinedButton(
                    onClick = { showTeacherDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("교사 LLM 변경", fontSize = 12.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Active Teacher Badge + Status Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CardAlt)
                    .border(1.dp, BorderDark, RoundedCornerShape(12.dp))
                    .clickable { showTeacherDialog = true }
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

        // 2. KPI Metrics Row (2x2)
        item {
            val kb = state.studentBytesV1 / 1024f
            val mb = kb / 1024f
            val selfPct = if (state.totalSteps > 0) (state.studentSoloCount * 100f / state.totalSteps) else 0f
            val discovered = state.intents.count { it.origin != "base" }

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
                        value = "${"%.1f".format(selfPct)}%",
                        sub = "단독 ${state.studentSoloCount}회 · 교사위임 ${state.teacherConsultCount}회",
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

        // 3. 3-Agent Auto-Loop Controls
        item {
            SectionCard(title = "3단계 자가 개선 자동 순환 제어") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { vm.toggleAutoLoop() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isAutoRunning) AccentAmber else AccentBlue
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1.3f),
                    ) {
                        Text(
                            if (state.isAutoRunning) "⏸ 순환 일시정지" else "▶ 자동 순환 시작",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }
                    OutlinedButton(
                        onClick = { vm.runSingleQuestionerStep() },
                        enabled = !state.isAutoRunning && !state.isBusyStep,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(0.9f),
                    ) {
                        Text("⏭ 1스텝", fontSize = 12.5.sp, color = TextPrimary)
                    }
                    OutlinedButton(
                        onClick = { vm.resetStudentToBase() },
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
                        onClick = { vm.setPreferUnlearned(true) },
                        label = { Text("미학습 기능 우선", fontSize = 11.5.sp) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentBlue.copy(alpha = 0.25f)),
                    )
                    FilterChip(
                        selected = !state.preferUnlearned,
                        onClick = { vm.setPreferUnlearned(false) },
                        label = { Text("36기능 랜덤", fontSize = 11.5.sp) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentBlue.copy(alpha = 0.25f)),
                    )
                    Spacer(Modifier.width(4.dp))
                    listOf(1800L to "느리게", 1000L to "보통", 300L to "빠르게").forEach { (ms, lbl) ->
                        FilterChip(
                            selected = state.stepDelayMs == ms,
                            onClick = { vm.setStepDelay(ms) },
                            label = { Text(lbl, fontSize = 11.5.sp) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentPurple.copy(alpha = 0.28f)),
                        )
                    }
                }
            }
        }

        // 4. Live 3-Stage Visual Pipeline Card
        item {
            SectionCard(title = "실시간 3단계 순환 흐름 (${state.loopPhase.label})") {
                val c = state.latestCycle
                if (c == null) {
                    Text(
                        "아직 실행된 순환이 없습니다. '▶ 자동 순환 시작' 또는 아래에서 직접 명령을 입력하면 질문자 → 학생 판단/보류 → 교사 지식 주입 → 가중치 갱신 과정이 여기에 실시간으로 표시됩니다.",
                        fontSize = 12.5.sp,
                        color = TextMuted,
                    )
                } else {
                    // Stage 1: Questioner
                    StageBox(
                        stepTag = "① 질문자 (${c.source})",
                        tagColor = AccentCyan,
                        headline = "\"${c.question}\"",
                        detail = if (c.questionDomainHint != null) "질문자 출제 도메인: ${c.questionDomainHint}" else "사용자 직접 테스트 입력",
                    )
                    Spacer(Modifier.height(8.dp))

                    // Stage 2: Student initial judgment
                    val sb = c.studentBefore
                    StageBox(
                        stepTag = if (sb.abstained) "② 학생 모델 · 판단 보류 (ABSTAIN)" else "② 학생 모델 · 1차 판단",
                        tagColor = if (sb.abstained) AccentAmber else AccentGreen,
                        headline = "${sb.label} · 확신도 ${"%.1f".format(sb.confidence * 100f)}% (${"%.2f".format(sb.latencyMs)}ms)",
                        detail = buildString {
                            append("로짓 ${"%.2f".format(sb.top1Score)} · 마진 ${"%.2f".format(sb.margin)} · 활성특징 ${"%.1f".format(sb.activeRatio * 100f)}%")
                            if (sb.abstainReasons.isNotEmpty()) {
                                append("\n보류 사유: ${sb.abstainReasons.joinToString(", ")}")
                            }
                        },
                    )

                    // Stage 3 & 4: Teacher -> Student Learning
                    if (c.teacherAdvice != null && c.absorbReport != null) {
                        Spacer(Modifier.height(8.dp))
                        val ta = c.teacherAdvice
                        val ab = c.absorbReport
                        val sa = c.studentAfter
                        StageBox(
                            stepTag = "③ 교사 (${ta.backendLabel}) → ④ 학생 자가 학습",
                            tagColor = AccentPurple,
                            headline = "${ta.label} (${ta.title}) · ${if (ab.createdNewClass) "신규 의도 생성 (+64KB)" else "기존 의도 보강"}",
                            detail = buildString {
                                append("스마트폰 기능: ${ta.description} [${ta.androidAction}]\n")
                                append("주입 발화 ${ab.examplesUsed}문장: ${ta.syntheticExamples.take(3).joinToString(" / ")}\n")
                                append("갱신 버킷 ${ab.changedBuckets}개 · 모델 ${"%.1f".format(ab.modelBytesV1 / 1024f)}KB (${ab.totalClasses}의도)")
                                if (sa != null) {
                                    append("\n✔ 학습 직후 재판단: ${sa.label} (${"%.1f".format(sa.confidence * 100f)}%, 보류=${if (sa.abstained) "예" else "아니오"})")
                                }
                            },
                        )
                    }
                }
            }
        }

        // 5. Direct User Input Tester
        item {
            SectionCard(title = "직접 스마트폰 명령 테스트") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = manualInput,
                        onValueChange = { manualInput = it },
                        placeholder = { Text("예: 볼륨을 높여줘, 손전등 켜줘", fontSize = 13.sp, color = TextMuted) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = BorderDark,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                        ),
                    )
                    Button(
                        onClick = {
                            if (manualInput.isNotBlank()) {
                                vm.testManualUtterance(manualInput)
                                manualInput = ""
                            }
                        },
                        enabled = !state.isBusyStep,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("분석", fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(8.dp))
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
                                .clickable { vm.testManualUtterance(sample) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(sample, fontSize = 11.5.sp, color = TextMuted)
                        }
                    }
                }
            }
        }

        // 6. Real-time Growth Chart (Model KB vs 1MB line & Self-Sufficiency %)
        item {
            SectionCard(title = "실시간 모델 용량(KB) & 자립률(%) 성장 그래프") {
                GrowthChart(points = state.growthHistory)
                Spacer(Modifier.height(6.dp))
                val progressTo1Mb = (state.studentBytesV1 / (1024f * 1024f)).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progressTo1Mb },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                    color = if (state.studentBytesV1 >= 1024 * 1024) AccentPurple else AccentBlue,
                    trackColor = CardAlt,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "현재 ${"%.1f".format(state.studentBytesV1 / 1024f)} KB (1MB 기준선 대비 ${"%.1f".format(state.studentBytesV1 * 100f / (1024f * 1024f))}%) · 파랑=용량(KB), 초록=자립률(%)",
                    fontSize = 11.sp,
                    color = TextMuted,
                )
            }
        }

        // 7. Tabs: Learned Intents vs Cycle Logs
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
                LogEntryCard(log)
            }
        } else {
            items(state.intents, key = { it.label }) { intent ->
                IntentItemCard(intent)
            }
        }

        item { Spacer(Modifier.height(36.dp)) }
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
        Text(sub, fontSize = 10.5.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            .padding(10.dp),
    ) {
        Text(stepTag, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tagColor)
        Spacer(Modifier.height(3.dp))
        Text(headline, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(3.dp))
        Text(detail, fontSize = 11.5.sp, color = TextMuted, lineHeight = 16.sp)
    }
}

@Composable
private fun GrowthChart(points: List<GrowthPoint>) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(130.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(BgDark)
            .padding(10.dp),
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
private fun LogEntryCard(log: CycleLogEntry) {
    val taught = log.teacherAdvice != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardDark)
            .border(1.dp, if (taught) AccentPurple.copy(alpha = 0.45f) else BorderDark, RoundedCornerShape(12.dp))
            .padding(11.dp),
    ) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
                "#${log.id} · ${if (taught) "보류 → 교사 학습" else "학생 단독 판단"}",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (taught) AccentPurple else AccentGreen,
            )
            Text(
                "${log.totalClassesAfter}의도 · ${"%.1f".format(log.modelBytesAfter / 1024f)}KB",
                fontSize = 11.sp,
                color = TextMuted,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text("\"${log.question}\"", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(2.dp))
        val detail = if (taught) {
            val ta = log.teacherAdvice!!
            "학생(${log.studentBefore.label}) → 교사 ${ta.label}(${ta.title}) · 재판단 ${log.studentAfter?.label ?: "-"}"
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
