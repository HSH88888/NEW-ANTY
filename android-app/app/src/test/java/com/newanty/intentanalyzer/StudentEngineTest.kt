package com.newanty.intentanalyzer

import com.newanty.intentanalyzer.engine.KoreanFeaturizer
import com.newanty.intentanalyzer.engine.SelfGrowingStudent
import org.junit.Assert.assertEquals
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
}
