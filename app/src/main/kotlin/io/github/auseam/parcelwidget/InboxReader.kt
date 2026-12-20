package io.github.auseam.parcelwidget

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.provider.Telephony

private class ReadCount(val name: String) {
    var rows = 0
    var bodies = 0
    var matches = 0
    var added = 0
    var issue: String? = null

    fun ingest(store: ParcelStore, sms: SmsEvent) {
        if (sms.body.isBlank()) return
        bodies++
        val pickups = store.parse(sms.body)
        if (pickups.isEmpty()) return
        matches += pickups.size
        added += store.ingest(sms, pickups)
    }

    fun summary(): String {
        val result = "$name $rows 条，有正文 $bodies 条，识别 $matches 件，新增 $added 件，已有 ${matches-added} 件"
        return issue?.let { "$result（$it）" } ?: result
    }
}

private fun readSource(count: ReadCount, read: () -> Unit) {
    try { read() }
    catch (_: SecurityException) { count.issue = "系统拒绝访问" }
    catch (_: RuntimeException) { count.issue = "读取中断" }
}

fun scanInbox(context: Context, days: Int = context.options().getInt("days",14).coerceIn(1,90),
              pendingMms: (() -> Unit)? = null): String {
    if (!context.allowed(Manifest.permission.READ_SMS)) return "未授予历史短信权限"
    val start = System.currentTimeMillis() - days * 86_400_000L
    val store = ParcelStore.get(context)
    val resolver = context.contentResolver
    val sms = ReadCount("短信")
    val mms = ReadCount("彩信")
    readSource(sms) {
        resolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("_id","address","body","date"),
            "date >= ?", arrayOf(start.toString()), "date ASC")?.use { rows ->
            while (rows.moveToNext()) {
                sms.rows++
                sms.ingest(store, SmsEvent(rows.getString(1).orEmpty(),rows.getString(2).orEmpty(),rows.getLong(3),providerId=rows.getLong(0)))
            }
        } ?: run { sms.issue = "系统未返回收件箱" }
    }
    var awaitingText = false
    readSource(mms) {
        // MMS provider timestamps are in seconds. Attachments (images, audio, video) are never opened.
        resolver.query(Telephony.Mms.Inbox.CONTENT_URI, arrayOf("_id","date"), "date >= ?",
            arrayOf((start / 1000).toString()), "date ASC")?.use { rows ->
            while (rows.moveToNext()) {
                mms.rows++
                val id = rows.getLong(0)
                val parts = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI,id).buildUpon().appendPath("part").build()
                val body = StringBuilder()
                resolver.query(parts, arrayOf("text"), "ct = ?", arrayOf("text/plain"), "seq ASC")?.use { text ->
                    while (text.moveToNext() && body.length <= 8192) {
                        text.getString(0)?.let { if (body.isNotEmpty()) body.append('\n'); body.append(it.take(8193)) }
                    }
                } ?: run { mms.issue = "部分文字未返回" }
                val received = rows.getLong(1)*1000
                if (body.isBlank() && System.currentTimeMillis() - received in 0..300_000L) awaitingText = true
                mms.ingest(store, SmsEvent("mms:$id",body.toString(),received,providerId=-id))
            }
        } ?: run { mms.issue = "系统未返回彩信收件箱" }
    }
    if (awaitingText) pendingMms?.invoke()
    // A previous process may have committed its rows and died before notifying the launcher.
    if (sms.added + mms.added > 0) store.notifyChanged() else PickupWidget.refresh(context)
    return "最近 $days 天\n${sms.summary()}\n${mms.summary()}"
}
