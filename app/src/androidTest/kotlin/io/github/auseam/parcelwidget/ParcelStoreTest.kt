package io.github.auseam.parcelwidget

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@RunWith(AndroidJUnit4::class)
class ParcelStoreTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val databaseName = "instrumentation-${UUID.randomUUID()}.db"
    private val store = ParcelStore(context, databaseName)
    private val sender = "synthetic-"+UUID.randomUUID()

    @After fun closeTestDatabase() {
        store.close()
        context.deleteDatabase(databaseName)
    }
    @Test fun oneOffDoesNotTeachTemplatesOrDuplicateOnRetry() {
        val before = store.templates.list()
        repeat(2) { assertTrue(store.addOnce("京东","G栋外卖柜旁边","","same-request")) }
        val row = store.widgetData().rows.single()
        assertEquals(WidgetText("G栋外卖柜旁边","京东  无取件码"),row.widgetText())
        store.setDone(row.id,true)
        assertEquals(0,store.widgetData().total)
        assertTrue(store.addOnce("京东","G栋外卖柜旁边","蓝袋 甲","another-request"))
        assertEquals(WidgetText("蓝袋 甲","京东  G栋外卖柜旁边"),store.widgetData().rows.single().widgetText())
        assertEquals(before,store.templates.list())
    }
    @Test fun packageIdentity(){assertEquals("io.github.auseam.parcelwidget",instrument.targetContext.packageName)}
    @Test fun pendingListKeepsTheSameLocationTogetherAcrossCarriers() {
        val now = System.currentTimeMillis()
        val parcels = listOf(
            "A101" to "顺丰  星苑5栋",
            "B202" to "中通  星苑6栋",
            "C303" to "中通  星苑5栋",
            "D404" to "东门驿站",
            "E505" to "顺丰  星苑5栋",
            "F606" to "东门驿站",
        )
        parcels.forEachIndexed { index, (code, station) ->
            val event = SmsEvent(sender, "synthetic notice $code", now + index * 1000L)
            assertEquals(1, store.ingest(event, listOf(Pickup(code, station, null))))
        }
        assertEquals(listOf("F606", "D404", "E505", "C303", "A101", "B202"),
            store.rowsForList(false).map { it.code })
        assertEquals(listOf("F606", "E505", "D404"), store.widgetData().rows.map { it.code })

        val latest = store.rowsForList(false).first()
        store.setDone(latest.id, true)
        assertEquals(listOf("E505", "C303", "A101", "D404", "B202"),
            store.rowsForList(false).map { it.code })
        store.setDone(store.rowsForList(false).first().id, true)
        store.setDone(store.rowsForList(false).first().id, true)
        assertEquals(listOf("F606", "E505", "D404"), store.rowsForList(true).map { it.code })
    }
    @Test fun duplicateScanRetainsCompletedAndSameCodeCanBelongToDifferentParcels(){
        val now=System.currentTimeMillis()
        val first=SmsEvent(sender,"【菜鸟驿站】运单号 ZT112345678901。取件码 A1234。",now,now-2000)
        // Distinct tracking numbers per run avoid contaminating repeated tests.
        val waybill=now.toString()
        val event=first.copy(body=first.body.replace("112345678901",waybill))
        assertEquals(1,store.ingest(event))
        val row=store.rows(false).first {it.received==now && it.code=="A1234"}
        store.setDone(row.id,true)
        assertEquals(0,store.ingest(event.copy(providerId=111,received=now+300)))
        assertEquals(0,store.ingest(event.copy(providerId=111,received=now+300)))
        assertFalse(store.rows(false).any {it.id==row.id})
        assertTrue(store.rows(true).any {it.id==row.id})
        assertEquals(0,store.ingest(event.copy(body=event.body+" 请尽快领取。",sent=now+1000,received=now+1000)))
        assertEquals(1,store.ingest(event.copy(body=event.body.replace(waybill,(now+1).toString()),sent=now+2000,received=now+2000)))
        store.setDone(row.id,false)
        assertTrue(store.rows(false).any {it.id==row.id})
    }
    @Test fun providerFirstAndAbsentServiceCentreTimeAreReconciled(){
        val now=System.currentTimeMillis()
        val event=SmsEvent(sender,"【圆通】取件码3-2068",now,0,222)
        assertEquals(1,store.ingest(event))
        assertEquals(0,store.ingest(event.copy(providerId=null,received=now+500,sent=now-800)))
        assertEquals(0,store.ingest(event.copy(providerId=223,received=now+10_000)))
        assertEquals(1,store.ingest(event.copy(providerId=224,received=now+700_000)))
    }
    @Test fun pasteThenScanAndRedeliveryRetainDoneState(){
        val now=System.currentTimeMillis()
        val body="【合成测试站】"+UUID.randomUUID()+" 取件码 A779"
        val paste=SmsEvent("",body,now,pasted=true)
        assertEquals(1,store.ingest(paste))
        val row=store.rows(false).first {it.received==now && it.code=="A779"}
        store.setDone(row.id,true)
        val actual=SmsEvent(sender,body,now-180_000,now-190_000,41)
        assertEquals(0,store.ingest(actual))
        assertEquals(0,store.ingest(actual.copy(received=now-179_500,sent=now-185_000,providerId=null)))
        assertEquals(0,store.ingest(actual.copy(received=now-45_000,sent=now-50_000,providerId=42)))
        assertTrue(store.rows(true).any {it.id==row.id})
        assertEquals(1,store.ingest(actual.copy(received=now+700_000,sent=now+690_000,providerId=43)))
        assertEquals(1,store.ingest(paste.copy(received=now+15L*86_400_000)))
    }
    @Test fun repeatedClipboardTextLinksToKnownNativeRowAfterReminderWindow(){
        val now=System.currentTimeMillis()
        val body="【合成站】"+UUID.randomUUID()+" 取件码897121"
        val event=SmsEvent(sender,body,now,now,520)
        assertEquals(1,store.ingest(event))
        val paste=SmsEvent("",body,now+500,pasted=true)
        assertEquals(0,store.ingest(paste))
        val row=store.rows(false).first {it.received==now && it.code=="897121"}
        store.setDone(row.id,true)
        assertEquals(0,store.ingest(paste.copy(received=now+3_600_000)))
        assertTrue(store.rows(true).any {it.id==row.id})
    }
    @Test fun schemaOneCompletedPasteSurvivesUpgradeAndInboxScan(){
        val name = databaseName
        val now=System.currentTimeMillis()
        val body="【校园驿站】取件码A780"
        val hash=java.security.MessageDigest.getInstance("SHA-256")
            .digest(("manual-paste\u0000"+body).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        context.openOrCreateDatabase(name,0,null).use { db ->
            db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY,fingerprint TEXT,received INTEGER,sent INTEGER,provider TEXT UNIQUE,broadcast INTEGER)")
            db.execSQL("CREATE TABLE parcels(id INTEGER PRIMARY KEY,event_id INTEGER,code TEXT,station TEXT,received INTEGER,tracking TEXT,done INTEGER,UNIQUE(event_id,code),UNIQUE(tracking,code))")
            db.execSQL("INSERT INTO events VALUES(1,?,?,1,NULL,1)",arrayOf(hash,now))
            db.execSQL("INSERT INTO parcels VALUES(1,1,'A780','校园驿站',?,NULL,1)",arrayOf(now))
            db.version=1
        }
        ParcelStore(context,name).use { upgraded ->
            assertEquals(0,upgraded.ingest(SmsEvent(sender,body,now-3000,now-3100,88)))
            assertEquals(emptyList<ParcelRow>(),upgraded.rows(false))
            assertEquals("A780",upgraded.rows(true).single().code)
            val id = upgraded.rows(true).single().id
            assertEquals(null,upgraded.rows(true).single().pickedDay)
            upgraded.setDone(id,true)
            assertEquals(null,upgraded.rows(true).single().pickedDay)
            upgraded.setDone(id,false)
            upgraded.setDone(id,true)
            assertEquals(java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE),upgraded.rows(true).single().pickedDay)
            upgraded.setDone(id,false)
            assertEquals(null,upgraded.rows(false).single().pickedDay)
        }
    }
    @Test fun replayOfUniqueOldPasteEnrichesSameCompletedParcel() {
        val now = System.currentTimeMillis()
        val paste = SmsEvent("", "【驿小哥】包裹已到南苑，取件码 A631", now-86_400_000, pasted=true)
        assertEquals(1,store.ingest(paste))
        val row = store.rows(false).single()
        store.setDone(row.id,true)
        store.writableDatabase.execSQL("UPDATE events SET notice_hash=NULL")
        store.writableDatabase.execSQL("UPDATE parcels SET station='驿小哥'")
        assertEquals(0,store.ingest(paste.copy(received=now)))
        assertEquals(row.id,store.rows(true).single().id)
        assertEquals("驿小哥  南苑",store.rows(true).single().station)
        assertTrue(store.rows(false).isEmpty())
    }

    @Test fun notificationDoesNotClaimYesterdaysCompletedCode() {
        val now = System.currentTimeMillis()
        val original = SmsEvent(sender, "【驿小哥】包裹已到南苑，取件码 A671", now-86_400_000, providerId=12)
        assertEquals(1, store.ingest(original))
        store.setDone(store.rows(false).single().id, true)
        val notice = SmsEvent("", original.body, now, notificationKey="message:$now")
        assertEquals(1, store.ingest(notice))
        assertEquals(0, store.ingest(notice))
        assertEquals(0, store.ingest(original.copy(providerId=13, received=now+500)))
        assertEquals(1, store.rows(true).size)
        assertEquals("驿小哥  南苑", store.rows(false).single().station)
    }

    @Test fun repostAfterProviderMergeDoesNotRestoreCompletedParcel() {
        val now = System.currentTimeMillis()
        val native = SmsEvent(sender, "【驿小哥】包裹已到A7，取件码 A649", now, providerId=183)
        val notice = SmsEvent("", native.body, now+100, notificationKey="same-conversation")
        assertEquals(1,store.ingest(native))
        assertEquals(0,store.ingest(notice))
        store.setDone(store.rows(false).single().id,true)
        assertEquals(0,store.ingest(notice.copy(received=now+2_000)))
        assertTrue(store.rows(false).isEmpty())
        assertEquals(1,store.rows(true).size)
        assertEquals(1,store.ingest(notice.copy(received=now+86_400_000)))
    }

    @Test fun differentNotificationConversationsDoNotShareDoneState() {
        val now = System.currentTimeMillis()
        val one = SmsEvent("", "【驿小哥】包裹已到A7，取件码 A649", now, notificationKey="conversation-A")
        assertEquals(1, store.ingest(one))
        store.setDone(store.rows(false).single().id, true)
        assertEquals(1, store.ingest(one.copy(received=now+2000, notificationKey="conversation-B")))
        assertEquals(0, store.ingest(one))
        assertEquals(1, store.rows(false).size)
        assertEquals(1, store.rows(true).size)
    }

    @Test fun notificationWithTitleSignatureMergesInEitherOrder() {
        val now = System.currentTimeMillis()
        for ((i, notificationFirst) in listOf(true, false).withIndex()) {
            val digits = "2-7-9843$i"
            val body = "您的快递已放在A7教学楼旁顺丰快递 $digits。"
            val full = "【顺丰速运】$body"
            val notice = SmsEvent("", body, now, notificationKey="test:$i")
            val native = SmsEvent(sender, full, now+500, providerId=140L+i)
            val parsed = PickupRules.parse(full)
            val results = if (notificationFirst) listOf(store.ingest(notice, parsed), store.ingest(native))
                else listOf(store.ingest(native), store.ingest(notice, parsed))
            assertEquals(listOf(1,0), results)
        }
    }

    @Test fun replayAddsLearnedCodeAlongsidePreviouslyRecognisedParcel() {
        val event=SmsEvent(sender,"【合成配送】货位B12-333。另一个包裹取件码8877。",System.currentTimeMillis(),providerId=129)
        val old=Pickup("8877","合成配送",null)
        val learned=Pickup("B12-333","合成配送  星苑4栋",null,byTemplate=true)
        assertEquals(1,store.ingest(event,listOf(old)))
        store.setDone(store.rows(false).single().id,true)
        assertEquals(1,store.ingest(event,listOf(old,learned)))
        assertEquals(0,store.ingest(event,listOf(old,learned)))
        assertEquals("8877",store.rows(true).single().code)
        assertEquals("B12-333",store.rows(false).single().code)
    }

    @Test fun burstAndConcurrentRedelivery(){
        val now=System.currentTimeMillis()
        val event=SmsEvent(sender,"【丰巢】取件码2-1-3086、C779",now,now)
        val pool=Executors.newFixedThreadPool(3)
        try {
            val result=pool.invokeAll(List(8){Callable{store.ingest(event)}})
            assertEquals(2,result.sumOf {it.get()})
            repeat(10) { i ->
                assertEquals(1,store.ingest(event.copy(body="【邮政】取件码 P90"+i,sent=now+i+1)))
            }
        } finally {pool.shutdown()}
    }
}
