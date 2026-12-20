package io.github.auseam.parcelwidget

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TemplateScreen(store: ParcelStore, initial: String, onExit: () -> Unit, onImported: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by rememberSaveable { mutableIntStateOf(if (initial.isBlank()) 0 else 2) }
    var raw by rememberSaveable { mutableStateOf(initial) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<SavedTemplate?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val saved by produceState(emptyList<SavedTemplate>(), revision) { value = withContext(Dispatchers.IO) { store.templates.list() } }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun back() {
        if (!busy) {
            error = ""
            when(stage) { 2 -> stage = 1; 1 -> stage = 0; else -> onExit() }
        }
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal=16.dp,vertical=8.dp),
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={back()},enabled=!busy){ Text("返回") }
            Text(listOf("短信模板","模板样本","标记短信")[stage],style=MaterialTheme.typography.titleLarge)
        }
        when(stage) {
            0 -> {
                Button(onClick={editing=null;raw="";error="";stage=1}) { Text("新建模板") }
                if(saved.isEmpty()) Text("还没有短信模板")
                LazyColumn(Modifier.weight(1f)) {
                    items(saved,key={it.id}) { item ->
                        val code = item.rule.slots[Mark.CODE.ordinal]
                        Text(item.rule.name,style=MaterialTheme.typography.titleMedium)
                        Text(code.before + "〔取件码〕" + code.after)
                        Row {
                            TextButton({editing=item.id;raw="";error="";stage=1}) { Text("重新标记") }
                            TextButton({removing=item}) { Text("删除") }
                        }
                        HorizontalDivider()
                    }
                }
            }
            1 -> {
                OutlinedTextField(raw,{raw=it.take(8192);error=""},Modifier.fillMaxWidth(),
                    label={Text("快递短信样本")},minLines=3,maxLines=6)
                Row {
                    TextButton({
                        val clip=context.getSystemService(ClipboardManager::class.java).primaryClip
                        val body=clip?.takeIf { it.itemCount>0 }?.getItemAt(0)?.text?.toString()
                        if (body.isNullOrBlank()) error="剪贴板里没有短信文字" else {raw=body.take(8192);error=""}
                    }) { Text("粘贴短信") }
                    Button(onClick={error="";stage=2},enabled=raw.isNotBlank()) { Text("开始标记") }
                }
            }
            else -> TemplateMarker(templateText(raw),busy) { rule ->
                busy=true;error=""
                scope.launch {
                    val failure = withContext(Dispatchers.IO) {
                        runCatching {
                            store.templates.save(editing,rule)
                            val added = store.ingest(SmsEvent("",raw,System.currentTimeMillis(),pasted=true))
                            if (added>0) store.notifyChanged()
                        }.exceptionOrNull()
                    }
                    busy=false
                    if (failure==null) onImported() else error="保存未完成，请重试"
                }
            }
        }
        if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
    }
    removing?.let { item ->
        AlertDialog(onDismissRequest={removing=null},title={Text("删除这个模板？")},
            text={Text("以后将停止使用该模板识别短信，已添加的包裹会保留。")},
            confirmButton={TextButton({
                removing=null
                scope.launch {
                    val ok=withContext(Dispatchers.IO){runCatching { store.templates.delete(item.id) }.isSuccess}
                    if(ok) revision++ else error="模板删除失败，请重试"
                }
            }){Text("删除模板")}},dismissButton={TextButton({removing=null}){Text("取消")}})
    }
}

@Composable
private fun ColumnScope.TemplateMarker(body: String, busy: Boolean, save: (SmsTemplate)->Unit) {
    var selected by rememberSaveable(body) { mutableIntStateOf(0) }
    var starts by rememberSaveable(body) { mutableStateOf(intArrayOf(-1,-1,-1)) }
    var ends by rememberSaveable(body) { mutableStateOf(intArrayOf(-1,-1,-1)) }
    val ranges = Mark.entries.filter { starts[it.ordinal] >= 0 }.associateWith {
        starts[it.ordinal]..ends[it.ordinal]
    }
    val training=remember(body,ranges) {
        if (ranges.size==3) runCatching { SmsTemplate.learn(body,ranges) } else null
    }
    val marks = ranges.flatMap { (field,range) -> listOf(field.ordinal,range.first,range.last) }.toIntArray()
    CharacterPicker(body,busy,selected,{ selected=it.ordinal },marks) { field, range, _ ->
        starts=starts.copyOf().also { it[field.ordinal]=range.first }
        ends=ends.copyOf().also { it[field.ordinal]=range.last }
    }
    Mark.entries.forEach { mark ->
        Text(mark.label+"  "+(ranges[mark]?.let(body::substring) ?: "待选择"),
            style=MaterialTheme.typography.bodyMedium,maxLines=2)
    }
    training?.exceptionOrNull()?.message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
    Button(onClick={training?.getOrNull()?.let(save)},enabled=!busy && training?.isSuccess==true,
        modifier=Modifier.fillMaxWidth()) {Text(if(busy) "正在保存" else "保存模板并添加本件")}
}

@Composable
internal fun ColumnScope.CharacterPicker(
    body: String, busy: Boolean, selected: Int, onSelect: (Mark) -> Unit,
    marks: IntArray, reset: Int = 0, gridModifier: Modifier = Modifier.weight(1f), onRange: (Mark, IntRange, Boolean) -> Unit
) {
    val offsets = remember(body) {
        buildList {
            var pos=0
            while(pos<body.length){add(pos);pos=body.offsetByCodePoints(pos,1)}
            add(pos)
        }
    }
    // Each triple identifies the field and the inclusive UTF-16 range in the original text.
    val highlights = remember(marks,selected) {
        IntArray(body.length) { -1 }.also { result ->
            for (index in marks.indices step 3) {
                val field = marks[index]
                for (pos in marks[index+1]..marks[index+2]) {
                    if (result[pos] != selected) result[pos] = field
                }
            }
        }
    }
    var anchor by rememberSaveable(body,reset) { mutableIntStateOf(-1) }
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        Mark.entries.forEach { field ->
            FilterChip(selected==field.ordinal,{onSelect(field);anchor=-1},enabled=!busy,label={Text(field.label)})
        }
    }
    Text("依次点选字段的首字和尾字；单字点一次。",style=MaterialTheme.typography.bodySmall)
    val colors=listOf(MaterialTheme.colorScheme.primaryContainer,MaterialTheme.colorScheme.tertiaryContainer,MaterialTheme.colorScheme.secondaryContainer)
    LazyVerticalGrid(GridCells.Adaptive(38.dp),gridModifier.fillMaxWidth(),
        horizontalArrangement=Arrangement.spacedBy(2.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
        items(offsets.size-1) { i ->
            val letter=body.substring(offsets[i],offsets[i+1])
            val marked=Mark.entries.getOrNull(highlights[offsets[i]])
            val bg=marked?.let { colors[it.ordinal] } ?: MaterialTheme.colorScheme.surfaceVariant
            Box(Modifier.heightIn(min=42.dp).background(bg,MaterialTheme.shapes.small)
                .semantics { contentDescription="第"+(i+1)+"字 "+letter+(marked?.let { " "+it.label }.orEmpty()) }
                .clickable(enabled=!busy) {
                    val from=if(anchor<0) i else minOf(anchor,i)
                    val to=if(anchor<0) i else maxOf(anchor,i)
                    onRange(Mark.entries[selected], offsets[from] until offsets[to+1], anchor < 0)
                    anchor=if(anchor<0) i else -1
                },contentAlignment=Alignment.Center) {
                Text(if (letter.isBlank()) "·" else letter, color = contentColorFor(bg))
            }
        }
    }
}
