package com.newanty.intentanalyzer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.io.FileOutputStream

/**
 * 4:3 폴드 펼친 화면(992x894dp) 콕핏 렌더링 + 사용자 오답 수정(교정) 흐름을 실기기 없이 확인하는 스모크 테스트.
 * - 콕핏/교정 다이얼로그/교정 후 화면을 PNG로 남긴다.
 * - 교정 후 학생 재판별이 정답 의도로 바뀌는지 검증한다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w992dp-h894dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldLayoutSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    private fun waitUntil(timeoutMs: Long, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < deadline) {
            Thread.sleep(120)
            idle()
        }
        idle()
    }

    private fun shot(dir: String, name: String, bitmap: Bitmap) {
        val out = File(dir, name)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT=${out.absolutePath} ${bitmap.width}x${bitmap.height}")
    }

    private fun captureDecor(dir: String, name: String) {
        val view = composeRule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        shot(dir, name, bmp)
    }

    @Test
    fun foldCockpitAndUserCorrectionFlow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = AnalyzerViewModel(app)
        val shotDir = System.getProperty("foldShotDir") ?: "/workspace/downloads"

        composeRule.setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0A0F1A),
                    surface = Color(0xFF131B2E),
                    primary = Color(0xFF4F8CFF),
                    onPrimary = Color.White,
                    onBackground = Color(0xFFEAF0FC),
                    onSurface = Color(0xFFEAF0FC),
                ),
            ) {
                Surface { IntentAnalyzerScreen(vm) }
            }
        }

        waitUntil(120_000) { vm.uiState.value.isReady }

        // 1회 실제 순환 실행(질문자/사용자 발화 → 학생 → 교사 → 학습 → 재판별)
        vm.testManualUtterance("손전등 켜줘")
        waitUntil(90_000) { vm.uiState.value.logs.isNotEmpty() && !vm.uiState.value.isBusyStep }
        captureDecor(shotDir, "fold_cockpit.png")

        val cycleState = vm.uiState.value
        println("PRE logs=${cycleState.logs.size} busy=${cycleState.isBusyStep} banner=${cycleState.statusBanner}")
        val before = cycleState.latestCycle
            ?: throw AssertionError("순환 실행 미완료: ${cycleState.statusBanner}")
        val classesBefore = cycleState.studentClasses

        // [오답 수정] → 검색 → FLASHLIGHT 선택 → 교정·학습
        composeRule.onAllNodesWithText("✎ 오답 수정", substring = true).onFirst().performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing) {
            val dv = dialog.window!!.decorView
            val bmp = Bitmap.createBitmap(dv.width.coerceAtLeast(1), dv.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            dv.draw(Canvas(bmp))
            shot(shotDir, "fold_correction_dialog.png", bmp)
        }

        composeRule.onNodeWithTag("correction_search").performTextInput("손전등")
        idle()
        composeRule.onNodeWithTag("correction_candidate_FLASHLIGHT").performClick()
        idle()
        composeRule.onNodeWithTag("correction_confirm").performClick()
        waitUntil(60_000) { vm.uiState.value.correctionCount >= 1 && !vm.uiState.value.isBusyStep }
        captureDecor(shotDir, "fold_after_correction.png")

        val st = vm.uiState.value
        val after = st.latestCycle!!
        println(
            "STATE ready=${st.isReady} classes=$classesBefore->${st.studentClasses} intents=${st.intents.size} " +
                "corrections=${st.correctionCount} before=${before.studentBefore.label} " +
                "after=${after.studentAfter?.label} advice=${after.teacherAdvice?.label} banner=${st.statusBanner}"
        )
        // 사용자 교정이 실제로 학습·재판별·저장까지 이어졌는지 검증
        assertEquals(1, st.correctionCount)
        assertEquals("사용자 직접 교정", after.teacherAdvice?.backendLabel)
        assertEquals("FLASHLIGHT", after.teacherAdvice?.label)
        assertEquals("FLASHLIGHT", after.studentAfter?.label)
        assertEquals(classesBefore + 1, st.studentClasses)
        assertTrue(st.intents.any { it.label == "FLASHLIGHT" })
        assertTrue(st.statusBanner.startsWith("사용자 교정 완료"))
        println("INTENTS=" + st.intents.joinToString(", ") { "${it.label}/${it.origin}/${it.replayCount}" })
    }

    /** 접힌 커버 화면(폰 폭)에서는 기존 단일 컬럼·탭 UI가 유지되는지 확인 */
    @Test
    @Config(sdk = [35], qualifiers = "w392dp-h830dp-xxhdpi")
    fun coverScreenKeepsSingleColumnLayout() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = AnalyzerViewModel(app)
        val shotDir = System.getProperty("foldShotDir") ?: "/workspace/downloads"

        composeRule.setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0A0F1A),
                    surface = Color(0xFF131B2E),
                    primary = Color(0xFF4F8CFF),
                    onPrimary = Color.White,
                    onBackground = Color(0xFFEAF0FC),
                    onSurface = Color(0xFFEAF0FC),
                ),
            ) {
                Surface { IntentAnalyzerScreen(vm) }
            }
        }
        waitUntil(120_000) { vm.uiState.value.isReady }
        vm.testManualUtterance("블루투스 연결해줘")
        waitUntil(90_000) { vm.uiState.value.logs.isNotEmpty() && !vm.uiState.value.isBusyStep }
        idle()

        captureDecor(shotDir, "cover_screen.png")
        val cs = vm.uiState.value
        println("COVERSTATE ready=${cs.isReady} msg=${cs.loadingMessage} logs=${cs.logs.size} banner=${cs.statusBanner}")
        // 폰 레이아웃: 단일 컬럼 헤더가 보이고, 아래로 스크롤하면 탭(순환 로그/학생 의도 목록)이 나온다
        assertEquals(1, composeRule.onAllNodesWithText("의도 분석기 · NEW-ANTY").fetchSemanticsNodes().size)
        repeat(3) {
            composeRule.onRoot().performTouchInput { swipeUp() }
            idle()
        }
        captureDecor(shotDir, "cover_screen_scrolled.png")
        println(
            "COVER logs=${vm.uiState.value.logs.size} classes=${vm.uiState.value.studentClasses} " +
                "tabs=${composeRule.onAllNodesWithText("순환 로그", substring = true).fetchSemanticsNodes().size}"
        )
    }
}
