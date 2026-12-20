package io.github.auseam.parcelwidget

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.util.UUID

data class ParcelRow(val id: Long, val code: String, val station: String, val received: Long, val pickedDay: String? = null)
data class WidgetData(val total: Int, val rows: List<ParcelRow>)
data class SmsEvent(val sender: String, val body: String, val received: Long, val sent: Long = 0, val providerId: Long? = null, val pasted: Boolean = false, val notificationKey: String? = null)

class ParcelStore internal constructor(context: Context, databaseName: String = "pickups.db") : SQLiteOpenHelper(context, databaseName, null, 4) {
    private val app = context.applicationContext
    internal val templates = TemplateBook(app)
    fun parse(body: String): List<Pickup> = PickupRules.parseWithTemplates(body, templates.list())
    val changes = MutableStateFlow(0L)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY, fingerprint TEXT NOT NULL, received INTEGER NOT NULL, sent INTEGER NOT NULL, provider TEXT UNIQUE, broadcast INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX event_lookup ON events(fingerprint,received)")
        db.execSQL("CREATE TABLE parcels (id INTEGER PRIMARY KEY, event_id INTEGER NOT NULL, code TEXT NOT NULL, station TEXT NOT NULL, received INTEGER NOT NULL, tracking TEXT, done INTEGER NOT NULL DEFAULT 0, picked_day TEXT, UNIQUE(event_id,code), UNIQUE(tracking,code))")
        db.execSQL("CREATE INDEX parcel_list ON parcels(done,received)")
        addSourceLinks(db)
        addNotificationSource(db)
    }
    private fun addSourceLinks(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE events ADD COLUMN body_hash TEXT")
        db.execSQL("ALTER TABLE events ADD COLUMN pasted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX event_body ON events(body_hash,received)")
        db.execSQL("CREATE TABLE aliases (key TEXT PRIMARY KEY, event_id INTEGER NOT NULL)")
        db.execSQL("INSERT INTO aliases SELECT 'p:'||provider,id FROM events WHERE provider IS NOT NULL")
        db.execSQL("INSERT OR IGNORE INTO aliases SELECT 's:'||fingerprint||':'||sent,id FROM events WHERE broadcast=1 AND sent>1")
    }
    private fun addNotificationSource(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE events ADD COLUMN notice_hash TEXT")
        db.execSQL("ALTER TABLE events ADD COLUMN notified INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX event_notice ON events(notice_hash,received)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        require(old in 1..3 && new == 4)
        if (old == 1) addSourceLinks(db)
        if (old < 3) addNotificationSource(db)
        db.execSQL("ALTER TABLE parcels ADD COLUMN picked_day TEXT")
    }
    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun findEvent(db: SQLiteDatabase, sms: SmsEvent, fingerprint: String, body: String, noticeHash: String, keys: List<String>): Long? {
        for(key in keys) {
            db.rawQuery("SELECT event_id FROM aliases WHERE key=?",arrayOf(key)).use {
                if(it.moveToFirst()) return it.getLong(0)
            }
        }
        // Identical reminders lacking a waybill are indistinguishable from another parcel
        // during this short window. A different sender, body or later delivery stays distinct.
        fun candidates(column: String, value: String, condition: String, window: Long): List<Long> =
            db.rawQuery("SELECT id FROM events WHERE $column=? AND $condition AND received BETWEEN ? AND ? ORDER BY ABS(received-?) LIMIT 2",
                arrayOf(value,(sms.received-window).toString(),(sms.received+window).toString(),sms.received.toString())).use {
                buildList { while(it.moveToNext()) add(it.getLong(0)) }
            }
        // Notifications lack a reliable sender number. Only one nearby matching message may be linked.
        if (sms.notificationKey != null) {
            // A re-post changes postTime. The provider may already have replaced the event fingerprint.
            db.rawQuery(
                "SELECT DISTINCT event_id FROM aliases JOIN events ON events.id=aliases.event_id " +
                    "WHERE aliases.key GLOB ? AND events.received BETWEEN ? AND ? LIMIT 2",
                arrayOf("notice:$fingerprint:*", (sms.received-600_000).toString(), (sms.received+600_000).toString())
            ).use { cursor ->
                if (cursor.count == 1 && cursor.moveToFirst()) return cursor.getLong(0)
            }
            candidates("fingerprint", fingerprint, "notified=1 AND provider IS NULL AND broadcast=0", 600_000)
                .singleOrNull()?.let { return it }
            return candidates("notice_hash", noticeHash, "notified=0", 600_000).let { hits ->
                if (hits.isEmpty()) candidates("body_hash", body, "notified=0", 600_000).singleOrNull()
                else hits.singleOrNull()
            }
        }
        if (!sms.pasted) {
            candidates("notice_hash", noticeHash, "notified=1 AND provider IS NULL AND broadcast=0", 600_000)
                .singleOrNull()?.let { return it }
        }
        // A v1 clipboard row can be linked only when its legacy digest matches.
        val legacyClipboard = digest("manual-paste\u0000" + sms.body.trim())
        val legacy = candidates("fingerprint",legacyClipboard,"body_hash IS NULL AND provider IS NULL AND broadcast=1 AND sent=1",14L*86_400_000).singleOrNull()
        if(legacy!=null) {
            db.execSQL("UPDATE events SET pasted=1,broadcast=0,body_hash=? WHERE id=?",arrayOf(body,legacy))
            return legacy
        }
        if(sms.pasted) {
            candidates("body_hash",body,"pasted=1",600_000).firstOrNull()?.let { return it }
            // A pre-1.0.2 paste had no location. A single exact old paste can be enriched once on replay.
            if (PickupRules.campusLocation(sms.body) != null) {
                candidates("body_hash",body,"pasted=1 AND notice_hash IS NULL AND provider IS NULL AND broadcast=0",90L*86_400_000)
                    .singleOrNull()?.let { return it }
            }
            // Only one real candidate can be safely associated with sender-less clipboard text.
            return candidates("body_hash",body,"(provider IS NOT NULL OR broadcast=1 OR notified=1)",14L*86_400_000).singleOrNull()
        }
        candidates("fingerprint",fingerprint,"1",600_000).firstOrNull()?.let { return it }
        // A paste can claim one actual package only; differing known senders remain separate.
        return candidates("body_hash",body,"pasted=1 AND provider IS NULL AND broadcast=0",14L*86_400_000).singleOrNull()
    }

    fun ingest(sms: SmsEvent, parsed: List<Pickup> = parse(sms.body)): Int {
        if (parsed.isEmpty()) return 0
        val db = writableDatabase
        val normalizedSender = sms.sender.trim().removePrefix("+86").replace(" ", "")
        val body = sms.body.trim()
        val bodyHash = digest(body)
        val fromNotification = sms.notificationKey != null
        val native = !sms.pasted && !fromNotification
        val noticeHash = digest(body.removePrefix("【顺丰速运】").trim())
        val fingerprint = digest((sms.notificationKey ?: normalizedSender) + "\u0000" + body)
        val provider = sms.providerId?.let { "$it:$fingerprint:" + sms.received }
        val keys = buildList {
            sms.notificationKey?.let {
                add("n:" + digest(it + "\u0000" + sms.received + "\u0000" + body))
                add("notice:$fingerprint:${sms.received}")
            }
            if(provider!=null) add("p:$provider")
            if(native && sms.sent>0) add("s:$fingerprint:" + sms.sent)
        }
        var promoted = false
        db.beginTransaction()
        try {
            val existing = findEvent(db,sms,fingerprint,bodyHash,noticeHash,keys)
            val fields = ContentValues().apply {
                if (!fromNotification || existing == null) put("body_hash",bodyHash)
                put("notice_hash", noticeHash)
                if(sms.pasted) put("pasted",1)
                else if (fromNotification) put("notified",1)
                else if(provider!=null) put("provider",provider) else put("broadcast",1)
                if(native) put("fingerprint",fingerprint)
                if(sms.sent>0) put("sent",sms.sent)
            }
            val eventId: Long
            if(existing!=null) {
                eventId=existing
                if(native) {
                    val pasteOnly = db.rawQuery("SELECT 1 FROM events WHERE id=? AND (pasted=1 OR notified=1) AND provider IS NULL AND broadcast=0",arrayOf(existing.toString())).use {it.moveToFirst()}
                    if(pasteOnly) {
                        fields.put("received",sms.received)
                        db.update("parcels",ContentValues().apply {put("received",sms.received)},"event_id=?",arrayOf(existing.toString()))
                        promoted=true
                    }
                }
                db.update("events",fields,"id=?",arrayOf(existing.toString()))
            } else {
                fields.put("fingerprint",fingerprint)
                fields.put("received",sms.received)
                fields.put("sent",sms.sent)
                fields.put("broadcast",if(native && provider==null) 1 else 0)
                eventId=db.insertOrThrow("events",null,fields)
            }
            for(key in keys) {
                val alias=ContentValues().apply {put("key",key); put("event_id",eventId)}
                db.insertWithOnConflict("aliases",null,alias,SQLiteDatabase.CONFLICT_IGNORE)
            }
            var added = 0
            if (existing != null) {
                val chosen = parsed.singleOrNull { it.byTemplate }
                if (chosen != null) {
                    val rows = db.rawQuery("SELECT code FROM parcels WHERE event_id=?", arrayOf(existing.toString())).use { c ->
                        buildList { while (c.moveToNext()) add(c.getString(0)) }
                    }
                    if (chosen.code !in rows) {
                        if (rows.size == 1 && parsed.size == 1) {
                            val values = ContentValues().apply { put("code",chosen.code); put("station",chosen.station) }
                            promoted = db.updateWithOnConflict("parcels",values,"event_id=?",arrayOf(existing.toString()),
                                SQLiteDatabase.CONFLICT_IGNORE) > 0 || promoted
                        } else if (insertParcel(db,eventId,chosen,sms.received)) {
                            added++
                        }
                    }
                }
                // Old releases kept only the display label. Recover the location when the same message is seen again.
                for (pickup in parsed) {
                    if (!pickup.byTemplate && PickupRules.campusLocation(pickup.station) == null) continue
                    val changed = db.update("parcels", ContentValues().apply { put("station", pickup.station) },
                        "event_id=? AND code=? AND station<>?", arrayOf(existing.toString(), pickup.code, pickup.station))
                    if (changed > 0) promoted = true
                }
            }
            if(existing==null) added=parsed.count {insertParcel(db,eventId,it,sms.received)}
            db.setTransactionSuccessful()
            return added
        } finally {
            db.endTransaction()
            if(promoted) notifyChanged()
        }
    }
    private fun insertParcel(db: SQLiteDatabase, eventId: Long, pickup: Pickup, received: Long): Boolean {
        val values = ContentValues().apply {
            put("event_id",eventId); put("code",pickup.code); put("station",pickup.station)
            put("received",received); pickup.tracking?.let { put("tracking",digest(it)) }
        }
        return db.insertWithOnConflict("parcels",null,values,SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }
    fun addManual(code: String, station: String): Boolean {
        if (!PickupRules.validCode(code)) return false
        return insertManual(Pickup(code,station.trim().take(40).ifBlank { "手动添加" },null), UUID.randomUUID().toString())
    }

    internal fun addOnce(company: String, place: String, code: String, requestId: String): Boolean {
        val pickup = oneOffPickup(company,place,code) ?: return false
        return insertManual(pickup, "once:$requestId")
    }

    private fun insertManual(pickup: Pickup, fingerprint: String): Boolean {
        val db = writableDatabase
        val stamp = System.currentTimeMillis()
        db.beginTransaction()
        try {
            // A configuration change can resume the same save after the transaction committed.
            db.rawQuery("SELECT 1 FROM events WHERE fingerprint=? LIMIT 1",arrayOf(fingerprint)).use {
                if (it.moveToFirst()) return true
            }
            val fields = ContentValues().apply {
                put("fingerprint", fingerprint); put("received",stamp); put("sent",0); put("broadcast",0)
            }
            val id = db.insertOrThrow("events",null,fields)
            val added = insertParcel(db,id,pickup,stamp)
            if (added) db.setTransactionSuccessful()
            return added
        } finally { db.endTransaction() }
    }
    fun setDone(id: Long, done: Boolean, actionDay: java.time.LocalDate = java.time.LocalDate.now()) {
        val status = if (done) 1 else 0
        val values = ContentValues().apply {
            put("done",status)
            if (done) put("picked_day",actionDay.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE))
            else putNull("picked_day")
        }
        if (writableDatabase.update("parcels",values,"id=? AND done<>?",arrayOf(id.toString(),status.toString())) > 0) notifyChanged()
    }
    fun notifyChanged(): Boolean {
        changes.update { it + 1 }
        return PickupWidget.refresh(app)
    }
    fun rows(done: Boolean, limit: Int = -1): List<ParcelRow> {
        val status = if (done) "1" else "0"
        return readableDatabase.rawQuery("SELECT id,code,station,received,picked_day FROM parcels WHERE done=? ORDER BY received DESC,id DESC LIMIT ?", arrayOf(status,limit.toString())).use { cursor ->
            buildList { while (cursor.moveToNext()) add(ParcelRow(cursor.getLong(0),cursor.getString(1),cursor.getString(2),cursor.getLong(3),cursor.getString(4))) }
        }
    }
    internal fun rowsForList(done: Boolean): List<ParcelRow> {
        val records = rows(done)
        if (done) return records
        // Parsed labels store "company  location"; standalone station names use the whole label.
        return records.groupBy { it.station.substringAfter("  ").trim() }.values.flatten()
    }
    fun widgetData(): WidgetData {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        try {
            val total = db.rawQuery("SELECT count(*) FROM parcels WHERE done=0",null).use { it.moveToFirst(); it.getInt(0) }
            val data = WidgetData(total, rows(false,3))
            db.setTransactionSuccessful()
            return data
        } finally { db.endTransaction() }
    }
    companion object {
        @Volatile private var instance: ParcelStore? = null
        fun get(context: Context): ParcelStore = instance ?: synchronized(this) {
            instance ?: ParcelStore(context.applicationContext).also { instance = it }
        }
    }
}
