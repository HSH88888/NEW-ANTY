package com.newanty.intentanalyzer

import com.newanty.intentanalyzer.engine.KoreanFeaturizer
import com.newanty.intentanalyzer.engine.SelfGrowingStudent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StudentEngineTest {
    @Test
    fun testNormalizationAndDynamicExpansion() {
        assertEquals("엄마한테 전화해줘", KoreanFeaturizer.normalize("엄마한테 전화해줘!!"))
        val feats = KoreanFeaturizer.hashFeatures("볼륨을 높여줘", 65536)
        assertTrue(feats.size > 20)

        val baseModel = File("src/main/assets/student_base.bin")
        if (baseModel.exists()) {
            val student = SelfGrowingStudent()
            student.loadFromFile(baseModel)
            assertEquals(6, student.classes)
            assertEquals(393283, student.modelBytesV1())
            assertEquals("CALL", student.predict("엄마한테 전화해줘").label)

            val rep = student.absorbTeacherKnowledge(
                label = "VOLUME",
                seedText = "볼륨을 높여줘",
                syntheticExamples = listOf(
                    "소리 좀 크게 올려줘", "음량 키워줘", "볼륨 낮춰줘", "스피커 소리 줄여줘",
                    "벨소리 무음으로 바꿔줘", "음소거 해줘", "미디어 소리 최대로", "볼륨 두 칸 올려줘"
                ),
                title = "볼륨 조절",
                description = "음량 조절",
            )
            assertTrue(rep.createdNewClass)
            assertEquals(7, student.classes)
            assertEquals("VOLUME", student.predict("음량 좀 키워줘").label)
            assertEquals("CALL", student.predict("엄마한테 전화해줘").label)
        }
    }

    /** 사용자가 '오답 수정'으로 새 의도를 지정하면 그 문장이 즉시 교정 의도로 재판별되어야 한다. */
    @Test
    fun testUserCorrectionCreatesIntentAndFlipsPrediction() {
        val baseModel = File("src/main/assets/student_base.bin")
        if (!baseModel.exists()) return

        val student = SelfGrowingStudent()
        student.loadFromFile(baseModel)

        val utterance = "블루투스 이어폰 연결해줘"
        val before = student.predict(utterance)
        assertTrue("교정 전에는 BLUETOOTH 의도가 없어야 한다", "BLUETOOTH" !in student.labels)

        // 사용자 교정: 정답 의도(BLUETOOTH) + 교사 36기능 지식/예문을 함께 주입
        val report = student.absorbTeacherKnowledge(
            label = "BLUETOOTH",
            seedText = utterance,
            syntheticExamples = listOf(
                "블루투스 켜줘", "블루투스 끄줘", "무선 이어폰 연결해줘", "블루투스 기기 검색해줘",
                "페어링 모드로 바꿔줘", "스피커랑 블루투스로 연결해줘", "블루투스 설정 열어줘",
            ),
            title = "블루투스 연결",
            description = "블루투스 기기 연결·해제",
            androidAction = "BluetoothAdapter.ACTION_REQUEST_ENABLE",
        )

        val after = student.predict(utterance)
        assertTrue(report.createdNewClass)
        assertEquals("BLUETOOTH", after.label)
        assertFalse("교정 후에는 판단을 보류하지 않아야 한다", after.abstained)
        assertTrue("교정 의도가 상위 1위여야 한다", after.top3.first().first == "BLUETOOTH")
        assertTrue("교정 전 판단과 달라져야 한다", before.label != after.label)
        // 기존 6개 의도는 망가지지 않아야 한다
        assertEquals("CALL", student.predict("엄마한테 전화해줘").label)
        assertEquals("OPEN_APP", student.predict("카카오톡 열어줘").label)

        // 영구 저장(grown_model.ikm2) 후 재로딩해도 교정이 유지되어야 한다
        val tmp = File.createTempFile("grown_correction", ".ikm2")
        try {
            student.saveV2(tmp)
            val reloaded = SelfGrowingStudent()
            reloaded.loadFromFile(tmp)
            assertEquals("BLUETOOTH", reloaded.predict(utterance).label)
            assertEquals(student.classes, reloaded.classes)
        } finally {
            tmp.delete()
        }
    }

    /** 기존에 보유한 의도로 교정할 때는 클래스를 늘리지 않고 해당 의도가 이 문장을 확정해야 한다. */
    @Test
    fun testUserCorrectionIntoExistingIntent() {
        val baseModel = File("src/main/assets/student_base.bin")
        if (!baseModel.exists()) return

        val student = SelfGrowingStudent()
        student.loadFromFile(baseModel)
        val classesBefore = student.classes

        val utterance = "메모 남겨줘"
        student.absorbTeacherKnowledge(
            label = "MEMO",
            seedText = utterance,
            syntheticExamples = listOf("메모해 줘", "방금 말한 거 적어둬", "노트에 기록해줘"),
            title = "메모 기록",
            description = "말한 내용을 메모장에 기록",
            androidAction = "NotesProvider.insert",
        )

        val after = student.predict(utterance)
        assertEquals(classesBefore, student.classes)
        assertEquals("MEMO", after.label)
        assertFalse(after.abstained)
    }
}
