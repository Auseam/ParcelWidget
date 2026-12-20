package io.github.auseam.parcelwidget

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.auseam.parcelwidget.ui.theme.ParcelTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    companion object { const val OPEN_PENDING = "io.github.auseam.parcelwidget.OPEN_PENDING" }
    private var page by mutableIntStateOf(0)
    private var status by mutableStateOf("")
    private var reading by mutableStateOf(false)
    private var receiving by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var notificationAccess by mutableStateOf(false)
    private val smsPermissions = arrayOf(Manifest.permission.READ_SMS,Manifest.permission.RECEIVE_SMS)
    private val request = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        syncPermissions()
        if (reading) { InboxChanges.arm(this); scan() }
    }
    private fun syncPermissions() {
        notificationAccess = notificationAccess(this)
        reading = allowed(Manifest.permission.READ_SMS)
        receiving = allowed(Manifest.permission.RECEIVE_SMS)
    }
    private fun scan() {
        if (busy) return
        busy = true
        ParcelWork.queue.execute {
            val result = scanInbox(applicationContext)
            runOnUiThread { status=result; busy=false }
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        syncPermissions()
        page = state?.getInt("page") ?: 0
        setContent { ParcelTheme { Screen() } }
        if (!options().getBoolean("asked",false) && (!reading || !receiving)) {
            options().edit().putBoolean("asked",true).apply()
            request.launch(smsPermissions)
        }
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("page",page) }
    override fun onResume() {
        super.onResume()
        syncPermissions()
        MessageNotifications.ensureConnected(this)
        if (reading) { InboxChanges.arm(this); scan() }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); if(intent.action==OPEN_PENDING) page=0 }
    @Composable private fun Screen() {
        val store = remember { ParcelStore.get(applicationContext) }
        val revision by store.changes.collectAsStateWithLifecycle()
        var add by rememberSaveable { mutableStateOf(false) }
        var templates by rememberSaveable { mutableStateOf(false) }
        var sample by rememberSaveable { mutableStateOf("") }
        var once by rememberSaveable { mutableStateOf<String?>(null) }
        var returnedText by remember { mutableStateOf("") }
        once?.let { body ->
            OneOffScreen(body,store,onBack={ returnedText=body; once=null },onSaved={
                once=null
                returnedText=""
                add=false
                page=0
            })
            return
        }
        if(templates) {
            TemplateScreen(store,sample,onExit={templates=false;sample=""},onImported={templates=false;sample="";page=0})
            return
        }
        val done = page==1
        var expanded by rememberSaveable { mutableStateOf<String?>(null) }
        val records by key(done) { produceState(emptyList<ParcelRow>(),revision) {
            value=withContext(Dispatchers.IO){ store.rowsForList(done) }
        } }
        val groups = remember(records,done) {
            if (done) records.groupBy { it.pickedDay.orEmpty() }.toSortedMap(reverseOrder()) else emptyMap()
        }
        BackHandler(page!=0){page=0}
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=16.dp)) {
            Text("取件码",fontWeight=FontWeight.Bold,style=MaterialTheme.typography.headlineLarge,modifier=Modifier.padding(top=18.dp,bottom=12.dp))
            TabRow(selectedTabIndex=page,containerColor=androidx.compose.ui.graphics.Color.Transparent) {
                listOf("待取件","已取件","设置").forEachIndexed { index, label -> Tab(page==index,{ page=index },text={Text(label)}) }
            }
            if(page==2) SettingsPage(onAdd={add=true},onTemplates={sample="";templates=true}) else {
                if(page==0 && (!reading || !receiving)){
                    TextButton({page=2}){Text("短信权限待设置")}
                }
                if(records.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) { Text(if(done) "暂无已取件记录" else "暂无待取件") }
                } else {
                    LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(vertical=10.dp)) {
                        if (done) {
                            groups.forEach { (day, parcels) ->
                                val open = expanded == day
                                item(key="day-$day") {
                                    TextButton(onClick={ expanded = if (open) null else day },modifier=Modifier.fillMaxWidth()) {
                                        Text(day.ifEmpty { "日期未知" },Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                                        Text("${parcels.size} 件  " + if (open) "▴" else "▾")
                                    }
                                }
                                if (open) items(parcels,key={it.id}) { ParcelItem(it,true,store) }
                            }
                        } else items(records,key={it.id}) { ParcelItem(it,false,store) }
                    }
                }
                if(!done) Button({add=true},modifier=Modifier.fillMaxWidth().padding(vertical=10.dp)){Text("添加取件码")}
            }
        }
        if(add) AddDialog(
            initial=returnedText,
            close={ add=false; returnedText="" },
            onOnce={ once=it },
            onTemplate={ sample=it; returnedText=""; add=false; templates=true }
        )
    }

    @Composable private fun ParcelItem(row: ParcelRow, done: Boolean, store: ParcelStore) {
        Column(Modifier.fillMaxWidth().padding(vertical=9.dp)) {
            Text(row.station,style=MaterialTheme.typography.labelLarge)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(row.code.ifBlank { "无取件码" },Modifier.weight(1f),style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                OutlinedButton({
                    val actionDay = java.time.LocalDate.now()
                    ParcelWork.queue.execute { store.setDone(row.id,!done,actionDay) }
                }) {
                    Text(if(done) "恢复待取" else "标记已取件")
                }
            }
            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(row.received)),style=MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
    }

    @Composable private fun SettingsPage(onAdd: ()->Unit, onTemplates: ()->Unit) {
        val prefs = remember { options() }
        var days by remember { mutableIntStateOf(prefs.getInt("days",14)) }
        var opacity by remember { mutableIntStateOf(prefs.getInt("opacity",45)) }
        var darkText by remember { mutableStateOf(prefs.getBoolean("darkText",false)) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onTemplates){Text("短信模板")}
            Text("桌面小部件",fontWeight=FontWeight.Bold)
            Text("背景不透明度  "+opacity+"%")
            Slider(value=opacity.toFloat(),valueRange=0f..100f,onValueChange={
                opacity=it.roundToInt()
            },onValueChangeFinished={
                prefs.edit().putInt("opacity",opacity).apply()
                ParcelWork.arrivals.execute { PickupWidget.refresh(applicationContext) }
            })
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("深色文字",Modifier.weight(1f))
                Switch(checked=darkText,onCheckedChange={
                    darkText=it; prefs.edit().putBoolean("darkText",it).apply()
                    ParcelWork.arrivals.execute { PickupWidget.refresh(applicationContext) }
                })
            }
            HorizontalDivider()
            Text("短信权限",fontWeight=FontWeight.Bold)
            Text("历史短信 · "+(if(reading) "已授权" else "未授权")+"     新短信 · "+(if(receiving) "已授权" else "未授权"))
            if(!reading || !receiving) {
                Row {
                    TextButton({request.launch(smsPermissions)}) {Text("授权短信")}
                    TextButton({startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:"+packageName)))}) {Text("系统设置")}
                }
                Text("授权入口不可用时，请检查安装来源对短信权限的限制。",style=MaterialTheme.typography.bodySmall)
            }
            Text("历史扫描范围")
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                listOf(1,7,14,30,90).forEach { value ->
                    FilterChip(selected=days==value,onClick={days=value;prefs.edit().putInt("days",value).apply()},label={Text(value.toString()+"天")})
                }
            }
            Button({scan()},enabled=reading && !busy){Text(if(busy) "扫描中" else "重新扫描短信")}
            if(status.isNotEmpty()) Text(status,style=MaterialTheme.typography.bodySmall)
            val last = prefs.getLong("lastSmsBroadcast", 0)
            Text(if (last == 0L) "尚未收到普通短信广播" else "上次普通短信广播  " +
                DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(last)),
                style=MaterialTheme.typography.bodySmall)
            TextButton({ startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text(if (notificationAccess) "短信应用通知 · 已授权" else "通过短信应用通知识别新件（可选）")
            }
            Text("适用于 5G 或服务信息。系统会授予通知使用权，取件码只处理默认短信应用的新通知。已清除的通知无法补扫。",
                style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onAdd){Text("手动添加或粘贴短信")}
        }
    }

    @Composable private fun AddDialog(initial: String, close: ()->Unit, onOnce: (String)->Unit, onTemplate: (String)->Unit) {
        var text by remember { mutableStateOf(initial) }
        var station by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest={if(!saving) close()},title={Text("添加取件码")},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value=text,onValueChange={text=it.take(8192);error=""},label={Text("取件码或短信")},maxLines=4)
                TextButton({
                    val clip=getSystemService(ClipboardManager::class.java).primaryClip
                    text=clip?.takeIf { it.itemCount>0 }?.getItemAt(0)?.text?.toString().orEmpty().take(8192)
                }){Text("从剪贴板粘贴")}
                if(PickupRules.validCode(text.trim().uppercase()))
                    OutlinedTextField(value=station,onValueChange={station=it.take(40)},label={Text("驿站名称（选填）")},singleLine=true)
                if (text.isNotBlank()) {
                    OutlinedButton(onClick={ onOnce(text) },enabled=!saving) { Text("选字添加，仅此一件") }
                }
                if(text.isNotBlank() && !PickupRules.validCode(text.trim().uppercase())) TextButton({onTemplate(text)},enabled=!saving){Text("用这条短信建模板")}
                if(error.isNotEmpty()) Text(error)
            }
        },confirmButton={TextButton(enabled=!saving && text.isNotBlank(),onClick={
            val body=text.trim()
            val code=body.uppercase()
            val manual=PickupRules.validCode(code)
            if(!manual && ParcelStore.get(applicationContext).parse(body).isEmpty()) error="未识别到取件码，可选字添加这一件，或建立模板"
            else {
                saving=true
                ParcelWork.queue.execute {
                    val store=ParcelStore.get(applicationContext)
                    val added=if(manual) store.addManual(code,station) else store.ingest(SmsEvent("",body,System.currentTimeMillis(),pasted=true))>0
                    if(added) store.notifyChanged()
                    runOnUiThread {
                        saving = false
                        if (added) { page = 0; close() }
                        else if (!manual) {
                            android.widget.Toast.makeText(this@MainActivity, "已核对已有记录，保留原取件状态", android.widget.Toast.LENGTH_SHORT).show()
                            close()
                        } else error = "保存失败，请重试"
                    }
                }
            }
        }){Text("保存")}},dismissButton={TextButton(enabled=!saving,onClick=close){Text("取消")}})
    }
}
