package io.github.auseam.parcelwidget

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TemplateUiTest {
    private val instrument=InstrumentationRegistry.getInstrumentation()
    private val context=instrument.targetContext
    private val ui=instrument.uiAutomation

    private fun node(label: String): AccessibilityNodeInfo {
        val until=SystemClock.elapsedRealtime()+90_000
        while (SystemClock.elapsedRealtime()<until) {
            val pending=ArrayDeque<AccessibilityNodeInfo>()
            ui.rootInActiveWindow?.let(pending::add)
            while(pending.isNotEmpty()) {
                val n=pending.removeFirst()
                if (n.text?.toString()==label || n.contentDescription?.toString()==label) return n
                for(i in 0 until n.childCount) n.getChild(i)?.let(pending::add)
            }
            SystemClock.sleep(200)
        }
        error("Missing UI control: "+label)
    }

    private fun tap(label: String) {
        var n=node(label)
        while(!n.isClickable) n=requireNotNull(n.parent)
        check(n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Could not tap "+label }
        instrument.waitForIdleSync()
    }

    @Test fun clipboardMarkPreviewAndSave() {
        // This fixture is run only on the project's dedicated Android emulator.
        val body="【星桥】送达星苑5栋，架位A2-351，请自取。"
        context.startActivity(Intent(context,MainActivity::class.java).setAction(MainActivity.OPEN_PENDING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        tap("设置")
        tap("短信模板")
        tap("新建模板")
        instrument.runOnMainSync {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("synthetic",body))
        }
        tap("粘贴短信")
        tap("开始标记")
        val text=templateText(body)
        for ((field,value) in listOf("快递公司" to "星桥","取件地点" to "星苑5栋","取件码" to "A2-351")) {
            tap(field)
            val first=text.indexOf(value)
            val last=first+value.length-1
            tap("第"+(first+1)+"字 "+text[first])
            tap("第"+(last+1)+"字 "+text[last])
            node(field+"  "+value)
        }
        ui.takeScreenshot()?.let { bitmap ->
            context.cacheDir.resolve("synthetic-template-preview.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
            }
            bitmap.recycle()
        }
        tap("保存模板并添加本件")
        node("待取件")
        val store=ParcelStore.get(context)
        assertTrue(store.rows(false).any {it.code=="A2-351" && it.station=="星桥  星苑5栋"})
        assertEquals(0,store.ingest(SmsEvent("synthetic",body,System.currentTimeMillis(),providerId=80913)))
        assertEquals(1,store.rows(false).count{it.code=="A2-351" && it.station=="星桥  星苑5栋"})
        assertEquals("星桥  星苑12栋",store.parse(body.replace("5栋","12栋").replace("A2-351","B17-846")).single().station)
    }
}
