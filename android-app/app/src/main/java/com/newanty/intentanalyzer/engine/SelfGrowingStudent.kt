package com.newanty.intentanalyzer.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * NEW-ANTY On-Device Self-Growing Student Intent Classifier (Kotlin).
 *
 * - Exact feature & FNV-1a signed-hashing parity with HSH88888/NEW (384KB, 6 base intents).
 * - Multi-signal Abstention (판단 보류) detection for unknown smartphone commands.
 * - Dynamic Class Expansion (C -> C+1, +64KB/class) with exact model.bin byte tracking.
 * - Balanced Row-SGD Contrastive Distillation with replay exemplars (protects base 6 intents).
 * - Full-weight Consolidation & IKM2 persistence to Android internal storage.
 */
object KoreanFeaturizer {
    private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val JONG = "ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"

    fun normalize(text: String): String {
        val nfc = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
        val sb = StringBuilder(nfc.length)
        var lastSpace = true
        for (ch in nfc) {
            val keep = (ch in 'a'..'z') || (ch in '0'..'9') || (ch in '\uAC00'..'\uD7A3')
            if (keep) {
                sb.append(ch)
                lastSpace = false
            } else if (!lastSpace) {
                sb.append(' ')
                lastSpace = true
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    fun jamoString(compact: String): String {
        val sb = StringBuilder(compact.length * 3)
        for (ch in compact) {
            val code = ch.code - 0xAC00
            if (code in 0 until 11172) {
                sb.append(CHO[code / 588])
                sb.append(JUNG[(code % 588) / 28])
                val j = code % 28
                sb.append(if (j != 0) JONG[j - 1] else '·')
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun fnv1a(s: String): Int {
        var h = 0x811C9DC5.toInt()
        val bytes = s.toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            h = (h xor (b.toInt() and 0xFF)) * 0x01000193
        }
        return h
    }

    /** Returns packed IntArray where high bit sign is encoded as +/- (bucket+1). */
    fun hashFeatures(text: String, buckets: Int): IntArray {
        val s = normalize(text)
        if (s.isEmpty()) return IntArray(0)
        val compact = s.replace(" ", "")
        val toks = s.split(' ')
        val jam = jamoString(compact)

        val est = (compact.length * 3) + (toks.size * 2) + (jam.length * 4) + 8
        val out = IntArray(est)
        var idx = 0

        fun emit(feat: String) {
            val h = fnv1a(feat)
            val b = ((h.toLong() and 0xFFFFFFFFL) % buckets.toLong()).toInt()
            val sign = if (((h ushr 16) and 1) == 0) 1 else -1
            if (idx < out.size) {
                out[idx++] = sign * (b + 1)
            }
        }

        val cl = compact.length
        for (n in 2..4) {
            if (cl >= n) {
                for (i in 0..cl - n) {
                    emit("c$n:${compact.substring(i, i + n)}")
                }
            }
        }
        for (i in toks.indices) {
            emit("w:${toks[i]}")
            if (i + 1 < toks.size) {
                emit("b:${toks[i]}_${toks[i + 1]}")
            }
        }
        val jl = jam.length
        for (n in 3..6) {
            if (jl >= n) {
                for (i in 0..jl - n) {
                    emit("j$n:${jam.substring(i, i + n)}")
                }
            }
        }
        return out.copyOf(idx)
    }
}

data class AbstainConfig(
    val minConfidence: Float = 0.80f,
    val minMargin: Float = 1.65f,
    val minTop1Score: Float = 2.00f,
    val minActiveRatio: Float = 0.24f,
    val minFeatures: Int = 2,
)

data class StudentPrediction(
    val text: String,
    val label: String,
    val abstained: Boolean,
    val abstainReasons: List<String>,
    val confidence: Float,
    val top1Score: Float,
    val top2Score: Float,
    val margin: Float,
    val activeRatio: Float,
    val featureCount: Int,
    val top3: List<Pair<String, Float>>,
    val latencyMs: Double,
)

data class AbsorbReport(
    val label: String,
    val createdNewClass: Boolean,
    val examplesUsed: Int,
    val totalClasses: Int,
    val modelBytesV1: Int,
    val changedBuckets: Int,
)

data class IntentInfo(
    val label: String,
    val title: String,
    val description: String,
    val androidAction: String,
    val origin: String, // "base" | "discovered"
    val replayCount: Int,
)

class SelfGrowingStudent(
    val abstainConfig: AbstainConfig = AbstainConfig(),
) {
    var buckets: Int = 65536
        private set
    var classes: Int = 0
        private set
    var scale: Float = 0.008f
        private set
    var temp: Float = 16.0f
        private set

    val labels = mutableListOf<String>()
    val titles = mutableMapOf<String, String>()
    val descriptions = mutableMapOf<String, String>()
    val androidActions = mutableMapOf<String, String>()
    val origin = mutableMapOf<String, String>()
    val replay = mutableMapOf<String, MutableList<String>>()

    private var weights: ByteArray = ByteArray(0) // class-major int8: classes * buckets

    companion object {
        private const val MAGIC_V1 = "IKM1"
        private const val MAGIC_V2 = "IKM2"

        private val BASE_TITLES = mapOf(
            "CALL" to "전화 걸기",
            "OPEN_APP" to "앱 실행",
            "MEMO" to "메모 기록",
            "TODO_ADD" to "할 일 추가",
            "TODO_CMD" to "할 일 목록 제어",
            "SEARCH" to "정보 검색",
        )

        private val BASE_DESCS = mapOf(
            "CALL" to "연락처나 번호로 전화를 겁니다.",
            "OPEN_APP" to "설치된 스마트폰 앱을 실행합니다.",
            "MEMO" to "말한 내용을 메모장에 기록합니다.",
            "TODO_ADD" to "할 일 목록에 새 작업을 추가합니다.",
            "TODO_CMD" to "할 일 항목을 완료·삭제·초기화합니다.",
            "SEARCH" to "웹·앱에서 정보를 검색합니다.",
        )

        private val BASE_ACTIONS = mapOf(
            "CALL" to "Intent.ACTION_DIAL",
            "OPEN_APP" to "PackageManager.launchIntent",
            "MEMO" to "NotesProvider.insert",
            "TODO_ADD" to "TodoRepository.insert",
            "TODO_CMD" to "TodoRepository.modify",
            "SEARCH" to "Intent.ACTION_WEB_SEARCH",
        )

        private val BASE_REPLAY = mapOf(
            "CALL" to listOf("엄마한테 전화해줘", "아빠한테 전화 걸어", "김부장한테 콜", "119 전화", "친구한테 통화 연결해줘", "회사에 전화 걸어줘"),
            "OPEN_APP" to listOf("카카오톡 열어줘", "유튜브 켜줘", "인스타그램 실행해", "네이버 지도 열어", "카톡 켜", "크롬 실행해줘"),
            "MEMO" to listOf("메모해 줘", "이건 메모야", "방금 말한 거 적어둬", "비밀번호 메모장에 기록해", "아이디어 메모해 놔", "노트에 적어줘"),
            "TODO_ADD" to listOf("우산 챙기기 추가해줘", "내일 3시 회의 일정 넣어줘", "할 일에 장보기 추가", "치과 예약 등록해", "택배 보내기 할 일 추가", "우유 사기 기억해둬"),
            "TODO_CMD" to listOf("1번 지워줘", "할 일 다 지워", "첫 번째 항목 완료 처리해", "목록 초기화해줘", "끝", "2번 삭제해"),
            "SEARCH" to listOf("유튜브에서 고양이 찾아줘", "네이버에서 맛집 검색해줘", "구글에 파이썬 검색", "근처 카페 찾아봐", "환율 정보 검색해", "영화 평점 찾아줘"),
        )
    }

    fun loadFromStream(stream: InputStream) {
        val raw = stream.readBytes()
        loadFromBytes(raw)
    }

    fun loadFromFile(file: File) {
        loadFromBytes(file.readBytes())
    }

    fun loadFromBytes(data: ByteArray) {
        require(data.size >= 24) { "Invalid model binary" }
        val magic = String(data, 0, 4, Charsets.US_ASCII)
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        buckets = bb.int
        classes = bb.int
        scale = bb.float
        temp = bb.float
        val headerLen = bb.int
        val headerBytes = ByteArray(headerLen)
        bb.get(headerBytes)

        labels.clear()
        titles.clear()
        descriptions.clear()
        androidActions.clear()
        origin.clear()
        replay.clear()

        when (magic) {
            MAGIC_V1 -> {
                val lbls = String(headerBytes, Charsets.UTF_8).split("\n")
                labels.addAll(lbls)
                for (l in lbls) {
                    titles[l] = BASE_TITLES[l] ?: l
                    descriptions[l] = BASE_DESCS[l] ?: "$l 의도"
                    androidActions[l] = BASE_ACTIONS[l] ?: "Android.Action.$l"
                    origin[l] = "base"
                    replay[l] = (BASE_REPLAY[l] ?: emptyList()).toMutableList()
                }
            }
            MAGIC_V2 -> {
                val meta = JSONObject(String(headerBytes, Charsets.UTF_8))
                val arr = meta.getJSONArray("labels")
                for (i in 0 until arr.length()) labels.add(arr.getString(i))
                val tObj = meta.optJSONObject("titles")
                val dObj = meta.optJSONObject("descriptions")
                val aObj = meta.optJSONObject("android_actions")
                val oObj = meta.optJSONObject("origin")
                val rObj = meta.optJSONObject("replay")
                for (l in labels) {
                    titles[l] = tObj?.optString(l, l) ?: l
                    descriptions[l] = dObj?.optString(l, "$l 의도") ?: "$l 의도"
                    androidActions[l] = aObj?.optString(l, "Android.Action.$l") ?: "Android.Action.$l"
                    origin[l] = oObj?.optString(l, "base") ?: "base"
                    val rList = mutableListOf<String>()
                    val ra = rObj?.optJSONArray(l)
                    if (ra != null) {
                        for (j in 0 until ra.length()) rList.add(ra.getString(j))
                    }
                    replay[l] = rList
                }
            }
            else -> throw IllegalArgumentException("Unsupported magic: $magic")
        }

        val need = classes * buckets
        weights = ByteArray(need)
        bb.get(weights)
    }

    fun saveV2(file: File): Int {
        val meta = JSONObject()
        meta.put("labels", JSONArray(labels))
        meta.put("titles", JSONObject(titles as Map<*, *>))
        meta.put("descriptions", JSONObject(descriptions as Map<*, *>))
        meta.put("android_actions", JSONObject(androidActions as Map<*, *>))
        meta.put("origin", JSONObject(origin as Map<*, *>))
        val rObj = JSONObject()
        for ((k, v) in replay) rObj.put(k, JSONArray(v))
        meta.put("replay", rObj)

        val metaBytes = meta.toString().toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(24 + metaBytes.size + weights.size)
        out.write(MAGIC_V2.toByteArray(Charsets.US_ASCII))
        val hdr = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        hdr.putInt(buckets)
        hdr.putInt(classes)
        hdr.putFloat(scale)
        hdr.putFloat(temp)
        hdr.putInt(metaBytes.size)
        out.write(hdr.array())
        out.write(metaBytes)
        out.write(weights)
        val bytes = out.toByteArray()
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return bytes.size
    }

    fun modelBytesV1(): Int {
        val labelLen = labels.joinToString("\n").toByteArray(Charsets.UTF_8).size
        return 24 + labelLen + (classes * buckets)
    }

    fun getIntentList(): List<IntentInfo> = labels.map { l ->
        IntentInfo(
            label = l,
            title = titles[l] ?: l,
            description = descriptions[l] ?: "",
            androidAction = androidActions[l] ?: "",
            origin = origin[l] ?: "base",
            replayCount = replay[l]?.size ?: 0,
        )
    }

    fun predict(text: String): StudentPrediction {
        val t0 = System.nanoTime()
        val feats = KoreanFeaturizer.hashFeatures(text, buckets)
        val C = classes
        val B = buckets
        val acc = IntArray(C)
        val strongHits = IntArray(C)
        val w = weights

        for (packed in feats) {
            val sg = if (packed > 0) 1 else -1
            val b = abs(packed) - 1
            var offset = b
            for (c in 0 until C) {
                val v = w[offset].toInt()
                acc[c] += sg * v
                if (abs(v) >= 4) strongHits[c]++
                offset += B
            }
        }

        val scores = FloatArray(C) { acc[it] * scale }
        val z = FloatArray(C) { scores[it] * temp }
        var maxZ = Float.NEGATIVE_INFINITY
        for (v in z) if (v > maxZ) maxZ = v
        val probs = FloatArray(C)
        var sumExp = 0.0
        for (c in 0 until C) {
            val e = exp((z[c] - maxZ).toDouble())
            probs[c] = e.toFloat()
            sumExp += e
        }
        if (sumExp > 0.0) {
            for (c in 0 until C) probs[c] = (probs[c] / sumExp).toFloat()
        }

        val order = (0 until C).sortedByDescending { scores[it] }
        val best = order[0]
        val second = if (order.size > 1) order[1] else best

        val top1Score = scores[best]
        val top2Score = if (order.size > 1) scores[second] else 0f
        val margin = top1Score - top2Score
        val conf = probs[best]
        val featCount = feats.size
        val activeRatio = if (featCount > 0) strongHits[best].toFloat() / featCount.toFloat() else 0f

        val reasons = mutableListOf<String>()
        if (featCount < abstainConfig.minFeatures) reasons.add("특징 부족(${featCount}개)")
        if (conf < abstainConfig.minConfidence) reasons.add("확신도 낮음(${"%.1f".format(conf * 100f)}%)")
        if (margin < abstainConfig.minMargin) reasons.add("1·2위 점수차 부족(${"%.2f".format(margin)})")
        if (top1Score < abstainConfig.minTop1Score) reasons.add("최고 로짓 약함(${"%.2f".format(top1Score)})")
        if (activeRatio < abstainConfig.minActiveRatio) reasons.add("학습 특징 부족(${"%.1f".format(activeRatio * 100f)}%)")

        val latencyMs = (System.nanoTime() - t0) / 1_000_000.0
        val top3 = order.take(3).map { labels[it] to probs[it] }

        return StudentPrediction(
            text = text,
            label = labels[best],
            abstained = reasons.isNotEmpty(),
            abstainReasons = reasons,
            confidence = conf,
            top1Score = top1Score,
            top2Score = top2Score,
            margin = margin,
            activeRatio = activeRatio,
            featureCount = featCount,
            top3 = top3,
            latencyMs = latencyMs,
        )
    }

    fun addClass(
        rawLabel: String,
        title: String = "",
        description: String = "",
        androidAction: String = "",
        originTag: String = "discovered",
    ): Boolean {
        val clean = rawLabel.trim().uppercase().replace(" ", "_")
        if (clean.isEmpty()) return false
        if (clean in labels) {
            if (title.isNotBlank() && titles[clean].isNullOrBlank()) titles[clean] = title
            if (description.isNotBlank() && descriptions[clean].isNullOrBlank()) descriptions[clean] = description
            if (androidAction.isNotBlank() && androidActions[clean].isNullOrBlank()) androidActions[clean] = androidAction
            return false
        }
        labels.add(clean)
        titles[clean] = title.ifBlank { clean }
        descriptions[clean] = description.ifBlank { "$clean 의도" }
        androidActions[clean] = androidAction.ifBlank { "Android.Action.$clean" }
        origin[clean] = originTag
        replay.getOrPut(clean) { mutableListOf() }

        // Expand flat int8 weights by +buckets bytes (+64KB)
        val newWeights = ByteArray((classes + 1) * buckets)
        System.arraycopy(weights, 0, newWeights, 0, weights.size)
        weights = newWeights
        classes += 1
        return true
    }

    private fun aggregateFeatures(text: String): HashMap<Int, Int> {
        val map = HashMap<Int, Int>()
        for (packed in KoreanFeaturizer.hashFeatures(text, buckets)) {
            val sg = if (packed > 0) 1 else -1
            val b = abs(packed) - 1
            map[b] = (map[b] ?: 0) + sg
        }
        return map
    }

    /**
     * Absorb Teacher knowledge via balanced Row-SGD on the target class row only.
     * Leaves all base class weights untouched to prevent catastrophic forgetting.
     */
    fun absorbTeacherKnowledge(
        label: String,
        seedText: String,
        syntheticExamples: List<String>,
        title: String = "",
        description: String = "",
        androidAction: String = "",
        epochs: Int = 30,
    ): AbsorbReport {
        val clean = label.trim().uppercase().replace(" ", "_")
        val created = addClass(clean, title, description, androidAction, "discovered")
        val targetIdx = labels.indexOf(clean)

        val positives = LinkedHashSet<String>()
        if (seedText.isNotBlank()) positives.add(seedText.trim())
        for (ex in syntheticExamples) {
            val t = ex.trim()
            if (t.isNotEmpty()) positives.add(t)
        }
        val posList = positives.toList()

        // Update replay buffer for this class
        val rBuf = replay.getOrPut(clean) { mutableListOf() }
        for (p in posList) {
            if (p !in rBuf) rBuf.add(p)
        }
        if (rBuf.size > 14) {
            val trim = rBuf.takeLast(14).toMutableList()
            replay[clean] = trim
        }

        // Gather negative replay from all other classes
        val negTexts = mutableListOf<String>()
        for (other in labels) {
            if (other == clean) continue
            negTexts.addAll(replay[other]?.take(6) ?: emptyList())
        }

        val posVecs = posList.map { aggregateFeatures(it) }
        val negVecs = negTexts.map { aggregateFeatures(it) }

        val activeBuckets = HashSet<Int>()
        for (v in posVecs) activeBuckets.addAll(v.keys)
        for (v in negVecs) activeBuckets.addAll(v.keys)

        val baseRowOffset = targetIdx * buckets
        val s = if (scale > 0f) scale else 0.008f
        val rowFloat = HashMap<Int, Float>(activeBuckets.size * 2)
        for (b in activeBuckets) {
            rowFloat[b] = weights[baseRowOffset + b].toInt() * s
        }

        // Compute max competing score for each positive
        val posComp = FloatArray(posList.size) { i ->
            val pred = predict(posList[i])
            val otherTop = if (pred.label != clean) pred.top1Score else pred.top2Score
            max(0f, otherTop)
        }

        val nPos = max(1, posVecs.size)
        val nNeg = max(1, negVecs.size)
        val sqrtPos = sqrt(nPos.toFloat())
        val sqrtNeg = sqrt(nNeg.toFloat())
        val posTarget = 4.4f
        val negTarget = -1.6f
        val lr = 0.45f
        val l2 = 0.012f

        val grad = HashMap<Int, Float>(activeBuckets.size * 2)
        for (ep in 0 until epochs) {
            val curLr = (lr * Math.pow(0.70, ep / max(1.0, epochs / 3.0))).toFloat()
            grad.clear()

            var posActive = 0
            for (i in posVecs.indices) {
                val vec = posVecs[i]
                if (vec.isEmpty()) continue
                var score = 0f
                var normSq = 0f
                for ((b, sg) in vec) {
                    score += (rowFloat[b] ?: 0f) * sg
                    normSq += (sg * sg).toFloat()
                }
                val desired = max(posTarget, min(6.2f, posComp[i] + 2.4f))
                val err = desired - score
                if (err > 0.05f) {
                    val norm = sqrt(max(16f, normSq))
                    val coeff = (err / norm) / sqrtPos
                    for ((b, sg) in vec) {
                        grad[b] = (grad[b] ?: 0f) + coeff * sg
                    }
                    posActive++
                }
            }

            var negActive = 0
            for (vec in negVecs) {
                if (vec.isEmpty()) continue
                var score = 0f
                var normSq = 0f
                for ((b, sg) in vec) {
                    score += (rowFloat[b] ?: 0f) * sg
                    normSq += (sg * sg).toFloat()
                }
                if (score > negTarget) {
                    val err = negTarget - score
                    val norm = sqrt(max(16f, normSq))
                    val coeff = (1.6f * err / norm) / sqrtNeg
                    for ((b, sg) in vec) {
                        grad[b] = (grad[b] ?: 0f) + coeff * sg
                    }
                    negActive++
                }
            }

            if (posActive == 0 && negActive == 0) break

            val decay = 1f - (curLr * l2)
            for (b in activeBuckets) {
                val cur = rowFloat[b] ?: 0f
                val g = grad[b] ?: 0f
                rowFloat[b] = (cur * decay + curLr * g).coerceIn(-1.0f, 1.0f)
            }
        }

        // Write quantized int8 weights directly into target row (consolidated)
        var changed = 0
        for ((b, valF) in rowFloat) {
            val q = (valF / s).roundToInt().coerceIn(-127, 127).toByte()
            if (weights[baseRowOffset + b] != q) {
                weights[baseRowOffset + b] = q
                changed++
            }
        }

        return AbsorbReport(
            label = clean,
            createdNewClass = created,
            examplesUsed = posList.size,
            totalClasses = classes,
            modelBytesV1 = modelBytesV1(),
            changedBuckets = changed,
        )
    }
}
