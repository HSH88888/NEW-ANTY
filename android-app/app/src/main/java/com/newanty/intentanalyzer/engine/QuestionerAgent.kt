package com.newanty.intentanalyzer.engine

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Dedicated ~2.4MB Questioner Model (질문자 모델).
 *
 * Strictly separated from Student and Teacher: its ONLY role is generating realistic
 * Korean smartphone voice commands across 36 smartphone functions (including colloquial
 * prefixes, suffixes, and STT spacing noise) to drive the self-improvement loop.
 */
data class GeneratedQuestion(
    val text: String,
    val sourceDomain: String,
    val strategy: String,
)

class QuestionerAgent {
    private val domains = linkedMapOf<String, List<String>>()
    private val rng = Random(System.currentTimeMillis())
    var totalUtterances: Int = 0
        private set
    var modelBytes: Int = 0
        private set

    fun loadFromStream(stream: InputStream) {
        val raw = stream.readBytes()
        modelBytes = raw.size
        require(raw.size >= 8 && String(raw, 0, 4, Charsets.US_ASCII) == "QST1") {
            "Invalid QST1 questioner binary"
        }
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        val numDomains = bb.int
        domains.clear()
        totalUtterances = 0

        for (i in 0 until numDomains) {
            val lblLen = bb.int
            val lblBytes = ByteArray(lblLen)
            bb.get(lblBytes)
            val label = String(lblBytes, Charsets.UTF_8)

            val payLen = bb.int
            val payBytes = ByteArray(payLen)
            bb.get(payBytes)
            val lines = String(payBytes, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }
            domains[label] = lines
            totalUtterances += lines.size
        }
    }

    fun domainCount(): Int = domains.size

    /**
     * Generate the next smartphone command utterance.
     * - preferUnlearned=true: prioritizes smartphone domains the Student hasn't learned yet (75% chance)
     *   while mixing 25% known domains to simultaneously verify retention & self-sufficiency.
     * - preferUnlearned=false: samples uniformly across all 36 smartphone functions.
     */
    fun nextQuestion(knownLabels: Set<String>, preferUnlearned: Boolean): GeneratedQuestion {
        val allKeys = domains.keys.toList()
        if (allKeys.isEmpty()) {
            return GeneratedQuestion("볼륨 좀 높여줘", "VOLUME", "fallback")
        }
        val unlearned = allKeys.filter { it !in knownLabels }

        val (pickedDomain, strategy) = if (preferUnlearned && unlearned.isNotEmpty() && rng.nextFloat() < 0.78f) {
            unlearned[rng.nextInt(unlearned.size)] to "미학습 기능 탐색"
        } else if (knownLabels.isNotEmpty() && rng.nextFloat() < 0.50f) {
            val knownAvail = allKeys.filter { it in knownLabels }
            if (knownAvail.isNotEmpty()) {
                knownAvail[rng.nextInt(knownAvail.size)] to "기학습 자립 검증"
            } else {
                allKeys[rng.nextInt(allKeys.size)] to "전체 36기능 랜덤"
            }
        } else {
            allKeys[rng.nextInt(allKeys.size)] to "전체 36기능 랜덤"
        }

        val pool = domains[pickedDomain] ?: listOf("볼륨 높여줘")
        val text = pool[rng.nextInt(pool.size)]
        return GeneratedQuestion(text = text, sourceDomain = pickedDomain, strategy = strategy)
    }
}
