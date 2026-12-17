package com.carlink.app.diagnostics

import com.carlink.app.update.AppVersion
import com.carlink.app.update.ReleaseRepo
import com.carlink.core.connection.FailureReason
import com.carlink.core.connection.ProgressStage
import com.carlink.core.connection.SessionState
import com.carlink.core.core.Engine
import com.carlink.core.core.Transport
import com.carlink.core.settings.WirelessPath
import com.shilapi.xcertplay.airplay.CarPlayRetrySignal
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * The complete allowlist for unattended reports. Never accept a session detail, device/phone
 * name, network identifier, log line or any of the reviewed report's free-form fields here.
 */
internal data class FailureSummary(
    val kind: Kind,
    val engine: Engine,
    val transport: Transport,
    val path: WirelessPath?,
    val reason: FailureReason,
    val stage: ProgressStage?,
    val versionCode: Int,
    val sdk: Int,
    val signal: CarPlayRetrySignal? = null,
) {
    enum class Kind { DROPPED, FAILED }

    val version get() = AppVersion(versionCode / 10000, versionCode / 100 % 100, versionCode % 100)
    val projection get() = if (engine == Engine.CARPLAY) "CarPlay" else "Android Auto"

    companion object {
        /** One event on loss of a working projection, plus a failure if recovery ultimately fails. */
        fun transition(before: SessionState, after: SessionState, versionCode: Int, sdk: Int): FailureSummary? {
            val connected = (before as? SessionState.Active)?.takeIf { it.phase == SessionState.Phase.Connected }
            return when (after) {
                is SessionState.Failed -> FailureSummary(Kind.FAILED, after.request.engine, after.request.transport,
                    after.path, after.reason, after.stage, versionCode, sdk)
                is SessionState.Active -> {
                    val retry = after.phase as? SessionState.Phase.Retrying ?: return null
                    if (retry.signal == CarPlayRetrySignal.DISPLAY_CHANGE) return null
                    if (connected == null || connected.request != after.request) return null
                    FailureSummary(Kind.DROPPED, after.request.engine, after.request.transport, connected.path,
                        retry.reason, retry.stage, versionCode, sdk, retry.signal)
                }
                // Idle includes deliberate disconnects. A permission prompt is not a connection failure.
                is SessionState.Blocked, SessionState.Idle -> null
            }
        }
    }
}

/** Bounded counters survive a night without internet. The random receipt identifies one upload, never a device. */
internal data class FailureBatch(
    val first: Long,
    val last: Long,
    val counts: Map<FailureSummary, Int>,
    val other: Int = 0,
    val receipt: UUID = UUID.randomUUID(),
) {
    val total get() = counts.values.sum() + other

    fun add(event: FailureSummary, now: Long): FailureBatch {
        if (event !in counts && counts.size >= MAX_ROWS) return copy(last = now, other = other + 1)
        return copy(last = now, counts = counts + (event to (counts.getOrDefault(event, 0) + 1)))
    }

    val marker get() = "<!-- shiro-report:$receipt -->"
    val title: String get() {
        val leading = counts.maxBy { it.value }.key
        return "[Shiro diagnostics] ${leading.projection} · ${leading.path ?: leading.transport} · ${leading.signal ?: leading.reason}"
    }

    fun body(): String = buildString {
        val clock = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        appendLine("CarLink Shiro automatically recorded $total connection ${if (total == 1) "event" else "events"}.")
        appendLine("First seen ${clock.format(Date(first))} UTC. Last seen ${clock.format(Date(last))} UTC.")
        appendLine()
        counts.entries.sortedByDescending { it.value }.forEach { (event, count) ->
            append("**$count × ${event.kind}** · ${event.projection} · ${event.transport}")
            event.path?.let { append(" · $it") }
            appendLine()
            appendLine("- Reason `${event.reason}`")
            event.signal?.let { appendLine("- CarPlay signal `$it`") }
            event.stage?.let { appendLine("- Stage `$it`") }
            appendLine("- Shiro ${event.version} · Android API ${event.sdk}")
            appendLine()
        }
        if (other > 0) appendLine("Other combinations · $other additional events\n")
        appendLine("DROPPED means a working projection started retrying. FAILED means the attempt ended in failure.")
        if (counts.keys.any { it.reason == FailureReason.LINK_TOO_WEAK }) {
            appendLine("LINK_TOO_WEAK is a general connection loss code. It does not measure Wi-Fi signal strength.")
        }
        appendLine("Full logs stay on the head unit. [Reading the codes](https://github.com/${ReleaseRepo.SHIRO.ownerRepo}/blob/main/docs/SHIRO.md#reading-the-codes)")
        append(marker)
    }

    fun encode(): String = JSONObject().apply {
        put("first", first)
        put("last", last)
        put("other", other)
        put("receipt", receipt.toString())
        put("rows", JSONArray().apply {
            counts.forEach { (e, n) ->
                put(JSONObject().apply {
                    put("kind", e.kind.name)
                    put("engine", e.engine.name)
                    put("transport", e.transport.name)
                    put("path", e.path?.name)
                    put("reason", e.reason.name)
                    put("stage", e.stage?.name)
                    put("signal", e.signal?.name)
                    put("versionCode", e.versionCode)
                    put("sdk", e.sdk)
                    put("count", n)
                })
            }
        })
    }.toString()

    companion object {
        const val MAX_ROWS = 8
        const val BATCH_DELAY = 60_000L
        const val COOLDOWN = 6 * 60 * 60_000L

        fun first(event: FailureSummary, now: Long) = FailureBatch(now, now, mapOf(event to 1))

        fun decode(raw: String): FailureBatch {
            val obj = JSONObject(raw)
            val rows = obj.getJSONArray("rows")
            require(rows.length() in 1..MAX_ROWS)
            val counts = linkedMapOf<FailureSummary, Int>()
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i)
                val event = FailureSummary(FailureSummary.Kind.valueOf(r.getString("kind")),
                    Engine.valueOf(r.getString("engine")), Transport.valueOf(r.getString("transport")),
                    r.optString("path").takeIf { it.isNotEmpty() }?.let(WirelessPath::valueOf),
                    FailureReason.valueOf(r.getString("reason")),
                    r.optString("stage").takeIf { it.isNotEmpty() }?.let(ProgressStage::valueOf),
                    r.getInt("versionCode"), r.getInt("sdk"),
                    r.optString("signal").takeIf { it.isNotEmpty() }?.let(CarPlayRetrySignal::valueOf))
                counts[event] = r.getInt("count")
            }
            return FailureBatch(obj.getLong("first"), obj.getLong("last"), counts, obj.getInt("other"),
                UUID.fromString(obj.getString("receipt")))
        }
    }
}
