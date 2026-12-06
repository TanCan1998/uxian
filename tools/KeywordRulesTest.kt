package io.github.tancan1998.uxian

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Pure-logic checks for message keyword matching, masking and envelope round trips. */

private fun envelope(value: Any): ByteBuffer {
    val out = ByteArrayOutputStream()
    out.write(0)
    write(out, value)
    val bytes = out.toByteArray()
    return ByteBuffer.allocateDirect(bytes.size).put(bytes).also { it.position(0) }
}

private fun write(out: ByteArrayOutputStream, value: Any?) {
    when (value) {
        null -> out.write(0)
        is String -> {
            out.write(7)
            val bytes = value.toByteArray(Charsets.UTF_8)
            out.write(bytes.size)
            out.write(bytes)
        }
        is Map<*, *> -> {
            out.write(13)
            out.write(value.size)
            for ((key, item) in value) {
                write(out, key)
                write(out, item)
            }
        }
        is List<*> -> {
            out.write(12)
            out.write(value.size)
            value.forEach { write(out, it) }
        }
        else -> throw IllegalArgumentException(value.javaClass.name)
    }
}

// Standalone reader mirroring Flutter StandardMessageCodec (the host uses the same wire format;
// the real host-side decode of a filtered envelope was verified on device with the virtual display).
private fun decode(buffer: ByteBuffer): Any? {
    val input = buffer.duplicate()
    input.position(0)
    check(input.get().toInt() == 0) { "success envelope expected" }
    return readValue(input)
}

private fun readValue(input: ByteBuffer): Any? = when (val type = input.get().toInt()) {
    0 -> null
    7 -> String(readBytes(input), Charsets.UTF_8)
    12 -> List(size(input)) { readValue(input) }
    13 -> {
        val map = LinkedHashMap<Any?, Any?>()
        repeat(size(input)) { map[readValue(input)] = readValue(input) }
        map
    }
    else -> throw IllegalArgumentException("unexpected type $type")
}

private fun size(input: ByteBuffer): Int = input.get().toInt().let {
    if (it < 254) it else if (it == 254) input.short.toInt() and 0xffff else input.int
}

private fun readBytes(input: ByteBuffer): ByteArray =
    ByteArray(size(input)).also { input.get(it) }

private fun session(type: String, id: String, nick: String, summary: String): Map<String, Any> =
    mapOf(
        "session" to mapOf(
            "sessionType" to type,
            "sessionId" to id,
            "userInfo" to mapOf("nick" to nick, "type" to "10", "userId" to "9"),
        ),
        "message" to mapOf("summary" to mapOf("summary" to summary)),
    )

private fun check(name: String, ok: Boolean) {
    if (!ok) throw AssertionError(name)
    println("PASS $name")
}

fun main() {
    val rules = KeywordRules.parse("鱼卖卖\n通知消息")
    check("parse trims blanks and keeps order", rules == listOf("鱼卖卖", "通知消息"))
    check("blank input yields no rules", KeywordRules.parse("  ").isEmpty())

    val assistant = JSONObject("""{"userInfo":{"nick":"卖家小助手"},"sessionType":"23"}""")
    check("normal session is kept", !KeywordRules.matchesSession(assistant, rules))
    check("nickname match", KeywordRules.matchesSession(assistant, KeywordRules.parse("卖家小助手")))
    check("notice session matched", KeywordRules.matchesSession(JSONObject("""{"nick":"通知消息"}"""), rules))

    val summaryHit = JSONObject("""{"session":{"nick":"荒***8"},"message":{"summary":{"summary":"我把鱼卖卖拉黑了"}}}""")
    check("summary text hides whole row", KeywordRules.matchesItem(summaryHit, rules))
    val plain = JSONObject("""{"session":{"nick":"荒***8"},"message":{"summary":{"summary":"还有吗"}}}""")
    check("normal chat kept", !KeywordRules.matchesItem(plain, rules))

    val stored = mapOf(
        "userIdType" to "22223184173120",
        "nick" to "鱼卖卖",
        "fishNick" to "鱼卖卖",
        "userInfo" to """{"nick":"鱼卖卖","logo":"x"}""",
        "timeStamp" to 1,
    )
    val masked = KeywordRules.maskProfile(stored, setOf("nick", "fishNick", "userInfo"), rules)
    check(
        "profile masked",
        masked != null && masked["nick"] == "已隐藏会话" &&
            (masked["userInfo"] as String).contains("已隐藏会话"),
    )
    check("source record untouched", stored["nick"] == "鱼卖卖")
    check("no mask without match", KeywordRules.maskProfile(stored, setOf("nick"), KeywordRules.parse("鱼买买")) == null)
    check("stored title decoded", KeywordRules.matchesStored("title", "5L2g5aW977yM5L2g5aW9", KeywordRules.parse("你好")))
    check(
        "stored summary fields",
        KeywordRules.matchesStored("summary", """{"summaryContent":"通知消息中心"}""", KeywordRules.parse("通知消息")),
    )

    val payload = envelope(
        mapOf(
            "data" to mapOf(
                "sessions" to listOf(
                    session("23", "1", "卖家小助手", "请领取配置单"),
                    session("3", "2", "通知消息", "有更新"),
                ),
            ),
        ),
    )
    val root = decode(payload) as Map<*, *>
    val data = root["data"] as Map<*, *>
    val sessions = data["sessions"] as List<*>
    val kept = sessions.filterNot { KeywordRules.matchesItem(it, rules) }
    check("sync rows filtered", kept.size == 1)
    val rebuilt = LinkedHashMap(root).apply {
        put("data", LinkedHashMap(data).apply { put("sessions", kept) })
    }
    val roundtrip = (decode(envelope(rebuilt)) as Map<*, *>)["data"] as Map<*, *>
    val rows = roundtrip["sessions"] as List<*>
    check(
        "host decodes filtered envelope",
        rows.size == 1 && ((rows[0] as Map<*, *>)["session"] as Map<*, *>)["sessionId"] == "1",
    )
    println("ALL PASS")
}
