package com.newanty.intentanalyzer.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

/**
 * Multi-Backend Real-Time Switchable Teacher Engine.
 *
 * Supports live switching inside the Android app between:
 *   1. ON_DEVICE_PHONE_EXPERT : High-capacity 262,144-bucket x 36-class trained Smartphone-Expert
 *                               classifier (phone_teacher.bin, ~9.4MB) + full 36-function Korean
 *                               Android smartphone manual & 3,600+ teaching paraphrases. 100% offline.
 *   2. OLLAMA_LOCAL           : Connects live over Wi-Fi to PC Ollama (e.g. qwen2.5:1.5b, gemma3:1b).
 *   3. OPENAI_COMPAT          : Connects live to any OpenAI-compatible or Gemini REST endpoint.
 */
enum class TeacherBackend(val displayName: String) {
    ON_DEVICE_PHONE_EXPERT("내장 스마트폰 전문 교사 (36기능 오프라인)"),
    OLLAMA_LOCAL("로컬 Ollama LLM (Wi-Fi 실시간 전환)"),
    OPENAI_COMPAT("외부/클라우드 LLM API (실시간 전환)"),
}

data class TeacherConfig(
    val backend: TeacherBackend = TeacherBackend.ON_DEVICE_PHONE_EXPERT,
    val ollamaUrl: String = "http://192.168.0.10:11434",
    val ollamaModel: String = "qwen2.5:1.5b",
    val apiUrl: String = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    val apiModel: String = "gemini-2.5-flash",
    val apiKey: String = "",
)

data class PhoneFunctionKnowledge(
    val label: String,
    val title: String,
    val description: String,
    val androidAction: String,
    val isBase: Boolean,
    val examples: List<String>,
)

data class TeacherAdvice(
    val action: String, // "existing" | "new"
    val label: String,
    val title: String,
    val description: String,
    val androidAction: String,
    val reason: String,
    val syntheticExamples: List<String>,
    val confidence: Float,
    val latencyMs: Double,
    val backendLabel: String,
)

class TeacherAgent {
    private var buckets: Int = 262144
    private var classes: Int = 0
    private var scale: Float = 0.008f
    private var temp: Float = 12.0f
    private val labels = mutableListOf<String>()
    private var weights: ByteArray = ByteArray(0)

    private val knowledgeMap = linkedMapOf<String, PhoneFunctionKnowledge>()
    private val rng = Random(System.currentTimeMillis())

    var teacherWeightsBytes: Int = 0
        private set
    var teacherKnowledgeBytes: Int = 0
        private set

    fun loadOnDeviceTeacher(weightsStream: InputStream, knowledgeStream: InputStream) {
        val wData = weightsStream.readBytes()
        teacherWeightsBytes = wData.size
        require(wData.size >= 24 && String(wData, 0, 4, Charsets.US_ASCII) == "IKM1") {
            "Invalid phone_teacher.bin"
        }
        val bb = ByteBuffer.wrap(wData).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        buckets = bb.int
        classes = bb.int
        scale = bb.float
        temp = bb.float
        val lblLen = bb.int
        val lblBytes = ByteArray(lblLen)
        bb.get(lblBytes)
        labels.clear()
        labels.addAll(String(lblBytes, Charsets.UTF_8).split('\n'))
        weights = ByteArray(classes * buckets)
        bb.get(weights)

        val kData = knowledgeStream.readBytes()
        teacherKnowledgeBytes = kData.size
        val root = JSONObject(String(kData, Charsets.UTF_8))
        val funcs = root.getJSONArray("functions")
        knowledgeMap.clear()
        for (i in 0 until funcs.length()) {
            val f = funcs.getJSONObject(i)
            val exArr = f.getJSONArray("examples")
            val exList = mutableListOf<String>()
            for (j in 0 until exArr.length()) exList.add(exArr.getString(j))
            val lbl = f.getString("label")
            knowledgeMap[lbl] = PhoneFunctionKnowledge(
                label = lbl,
                title = f.getString("title"),
                description = f.getString("description"),
                androidAction = f.getString("android_action"),
                isBase = f.optBoolean("is_base", false),
                examples = exList,
            )
        }
    }

    fun totalPhoneFunctions(): Int = knowledgeMap.size

    /** 36기능 전체 목록 (사용자 오답 수정 다이얼로그의 후보 목록). */
    fun phoneFunctions(): List<PhoneFunctionKnowledge> = knowledgeMap.values.toList()

    /** 라벨로 교사 지식(제목·설명·Android 액션·예문) 조회. 없으면 null. */
    fun knowledgeFor(label: String): PhoneFunctionKnowledge? =
        knowledgeMap[label.trim().uppercase().replace(" ", "_")]

    fun consult(
        utterance: String,
        studentKnownIntents: Map<String, String>,
        config: TeacherConfig,
    ): TeacherAdvice {
        return when (config.backend) {
            TeacherBackend.ON_DEVICE_PHONE_EXPERT -> consultOnDevice(utterance, studentKnownIntents)
            TeacherBackend.OLLAMA_LOCAL -> {
                try {
                    consultOllama(utterance, studentKnownIntents, config)
                } catch (e: Exception) {
                    val fb = consultOnDevice(utterance, studentKnownIntents)
                    fb.copy(
                        reason = "Ollama 연결 실패(${e.message?.take(40)}) → 내장 폰 전문 교사로 자동 폴백",
                        backendLabel = "폴백: 내장 폰 전문 교사",
                    )
                }
            }
            TeacherBackend.OPENAI_COMPAT -> {
                try {
                    consultOpenAiCompat(utterance, studentKnownIntents, config)
                } catch (e: Exception) {
                    val fb = consultOnDevice(utterance, studentKnownIntents)
                    fb.copy(
                        reason = "API 연결 실패(${e.message?.take(40)}) → 내장 폰 전문 교사로 자동 폴백",
                        backendLabel = "폴백: 내장 폰 전문 교사",
                    )
                }
            }
        }
    }

    private fun consultOnDevice(
        utterance: String,
        studentKnownIntents: Map<String, String>,
    ): TeacherAdvice {
        val t0 = System.nanoTime()
        val feats = KoreanFeaturizer.hashFeatures(utterance, buckets)
        val C = classes
        val B = buckets
        val acc = IntArray(C)
        val w = weights

        for (packed in feats) {
            val sg = if (packed > 0) 1 else -1
            val b = abs(packed) - 1
            var offset = b
            for (c in 0 until C) {
                acc[c] += sg * w[offset].toInt()
                offset += B
            }
        }

        val scores = FloatArray(C) { acc[it] * scale }
        var best = 0
        for (c in 1 until C) if (scores[c] > scores[best]) best = c

        var maxZ = Float.NEGATIVE_INFINITY
        val z = FloatArray(C) { scores[it] * temp }
        for (v in z) if (v > maxZ) maxZ = v
        var sumExp = 0.0
        for (v in z) sumExp += exp((v - maxZ).toDouble())
        val conf = (exp((z[best] - maxZ).toDouble()) / sumExp).toFloat()

        val label = labels[best]
        val info = knowledgeMap[label]
        val isExisting = label in studentKnownIntents

        // Sample 10 diverse curated Korean teaching examples for Student distillation
        val pool = info?.examples ?: listOf(utterance)
        val sampled = if (pool.size <= 10) pool else pool.shuffled(rng).take(10)

        val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
        return TeacherAdvice(
            action = if (isExisting) "existing" else "new",
            label = label,
            title = info?.title ?: label,
            description = info?.description ?: "$label 스마트폰 기능",
            androidAction = info?.androidAction ?: "Android.Action.$label",
            reason = if (isExisting) {
                "기존 의도 '$label(${info?.title ?: label})'에 해당 — 추가 표현 10문장으로 보강"
            } else {
                "학생이 모르는 스마트폰 기능 '${info?.title ?: label}($label)' 감지 — 신규 의도 추가 및 10문장 지식 주입"
            },
            syntheticExamples = sampled,
            confidence = conf,
            latencyMs = latencyMs,
            backendLabel = "내장 스마트폰 전문 교사 (36기능)",
        )
    }

    private fun buildSystemPrompt(): String =
        "너는 스마트폰 의도 분류기(Student)를 가르치는 교사 LLM이다. 반드시 유효한 JSON 객체 하나만 출력하라. " +
            "기존 의도에 정확히 해당하면 action='existing', 없으면 action='new'와 영문 대문자 SNAKE_CASE label을 만들고, " +
            "synthetic_examples에 같은 의도의 자연스러운 한국어 스마트폰 명령 8개를 넣어라. " +
            """형식: {"action":"existing|new","label":"VOLUME","title":"볼륨 조절","description":"짧은 한국어 설명","android_action":"AudioManager","reason":"이유","synthetic_examples":["문장1","문장2",...]}"""

    private fun buildUserPrompt(utterance: String, known: Map<String, String>): String {
        val list = known.entries.joinToString("\n") { "- ${it.key}: ${it.value}" }
        return "[학생이 알고 있는 의도]\n$list\n\n[학생 보류 발화]\n\"$utterance\"\n\nJSON으로 답하라."
    }

    private fun parseLlmJson(
        rawContent: String,
        utterance: String,
        known: Map<String, String>,
        latencyMs: Double,
        backendLabel: String,
    ): TeacherAdvice {
        val cleaned = rawContent.trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val jsonStr = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        val obj = JSONObject(jsonStr)
        val rawLbl = obj.optString("label", "CUSTOM_INTENT")
            .uppercase().replace(Regex("[^A-Z0-9_]+"), "_").trim('_').ifEmpty { "CUSTOM_INTENT" }
        val isExisting = rawLbl in known
        val examples = mutableListOf<String>()
        val arr = obj.optJSONArray("synthetic_examples")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty() && s.length <= 80 && s !in examples) examples.add(s)
            }
        }
        if (examples.isEmpty()) examples.add(utterance)

        return TeacherAdvice(
            action = if (isExisting) "existing" else "new",
            label = rawLbl,
            title = obj.optString("title", rawLbl),
            description = obj.optString("description", "$rawLbl 의도"),
            androidAction = obj.optString("android_action", "Android.Action.$rawLbl"),
            reason = obj.optString("reason", "$backendLabel 판단"),
            syntheticExamples = examples.take(10),
            confidence = 0.95f,
            latencyMs = latencyMs,
            backendLabel = backendLabel,
        )
    }

    private fun consultOllama(
        utterance: String,
        known: Map<String, String>,
        config: TeacherConfig,
    ): TeacherAdvice {
        val t0 = System.nanoTime()
        val url = URL("${config.ollamaUrl.trimEnd('/')}/api/chat")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        val body = JSONObject().apply {
            put("model", config.ollamaModel)
            put("stream", false)
            put("format", "json")
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", buildSystemPrompt()))
                put(JSONObject().put("role", "user").put("content", buildUserPrompt(utterance, known)))
            })
            put("options", JSONObject().put("temperature", 0.2).put("num_predict", 360))
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        val content = JSONObject(respText).getJSONObject("message").getString("content")
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        return parseLlmJson(content, utterance, known, ms, "Ollama (${config.ollamaModel})")
    }

    private fun consultOpenAiCompat(
        utterance: String,
        known: Map<String, String>,
        config: TeacherConfig,
    ): TeacherAdvice {
        val t0 = System.nanoTime()
        val url = URL(config.apiUrl.trim())
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (config.apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
        }
        val body = JSONObject().apply {
            put("model", config.apiModel)
            put("temperature", 0.2)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", buildSystemPrompt()))
                put(JSONObject().put("role", "user").put("content", buildUserPrompt(utterance, known)))
            })
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        val content = JSONObject(respText)
            .getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        return parseLlmJson(content, utterance, known, ms, "LLM API (${config.apiModel})")
    }
}
