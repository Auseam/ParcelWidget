package io.github.auseam.parcelwidget

import android.widget.Toast
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val FIELD_LIMIT = 80

private fun singleLine(value: String) = value.trim().replace(Regex("\\s+"), " ")

internal fun oneOffPickup(company: String, place: String, code: String): Pickup? {
    if (listOf(company,place,code).any { it.length > FIELD_LIMIT }) return null
    val location = singleLine(place)
    val number = singleLine(code)
    if (location.isEmpty() && number.isEmpty()) return null
    val label = listOf(singleLine(company), location).filter { it.isNotEmpty() }.joinToString("  ")
    return Pickup(number, label.ifEmpty { "手动添加" }, null)
}

internal data class WidgetText(val headline: String, val detail: String)

internal fun widgetText(code: String, station: String): WidgetText {
    if (code.isNotEmpty()) return WidgetText(code, station)
    val company = station.substringBefore("  ", "")
    return WidgetText(station.substringAfter("  "), listOf(company,"无取件码").filter { it.isNotEmpty() }.joinToString("  "))
}

internal fun ParcelRow.widgetText() = widgetText(code,station)

@Composable
internal fun OneOffScreen(body: String, store: ParcelStore, onBack: () -> Unit, onSaved: () -> Unit) {
    var selected by rememberSaveable { mutableIntStateOf(Mark.COMPANY.ordinal) }
    var fields by rememberSaveable { mutableStateOf(arrayOf("", "", "")) }
    var append by rememberSaveable { mutableStateOf(false) }
    var prefix by rememberSaveable { mutableStateOf("") }
    var marks by rememberSaveable { mutableStateOf(intArrayOf()) }
    var previousMarks by rememberSaveable { mutableStateOf(intArrayOf()) }
    fun withoutSelected() = marks.filterIndexed { index, _ -> marks[index - index % 3] != selected }.toIntArray()
    var reset by rememberSaveable { mutableIntStateOf(0) }
    var saving by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    val requestId = rememberSaveable { UUID.randomUUID().toString() }
    val company = fields[Mark.COMPANY.ordinal]
    val place = fields[Mark.PLACE.ordinal]
    val code = fields[Mark.CODE.ordinal]
    val pickup = oneOffPickup(company,place,code)

    val context = LocalContext.current
    if (saving) {
        LaunchedEffect(requestId) {
            val saved = withContext(Dispatchers.IO) {
                runCatching { store.addOnce(company,place,code,requestId) }.getOrDefault(false)
            }
            if (saved) {
                val refreshed = withContext(Dispatchers.IO) { runCatching { store.notifyChanged() }.getOrDefault(false) }
                if (!refreshed) Toast.makeText(context,"已保存，桌面刷新失败",Toast.LENGTH_SHORT).show()
                onSaved()
            } else {
                saving = false
                error = true
            }
        }
    }
    fun fits(value: String): Boolean {
        if (value.length <= FIELD_LIMIT) return true
        Toast.makeText(context,"每栏最多 ${FIELD_LIMIT} 字，请缩短选段",Toast.LENGTH_SHORT).show()
        return false
    }
    BackHandler { if (!saving) onBack() }
    val focus = LocalFocusManager.current
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                .padding(horizontal=16.dp,vertical=8.dp)
        ) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick=onBack,enabled=!saving) { Text("返回") }
                Text("仅添加这一件",style=MaterialTheme.typography.titleLarge)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val gridLimit = (maxHeight * 0.48f).coerceAtLeast(132.dp)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    CharacterPicker(body,saving,selected,{ field ->
                        focus.clearFocus()
                        selected = field.ordinal
                        append = false
                    },marks,reset,Modifier.heightIn(max=gridLimit)) { field, range, firstTap ->
                        focus.clearFocus()
                        if (firstTap) {
                            prefix = if (append) fields[field.ordinal] else ""
                            previousMarks = if (append) marks else withoutSelected()
                            append = false
                        }
                        val value = prefix + body.substring(range)
                        if (!fits(value)) return@CharacterPicker
                        marks = previousMarks + intArrayOf(field.ordinal,range.first,range.last)
                        fields = fields.copyOf().also { it[field.ordinal] = value }
                    }
                    Row(Modifier.padding(top=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        OutlinedTextField(fields[selected], {
                            if (!fits(it)) return@OutlinedTextField
                            fields = fields.copyOf().also { copy -> copy[selected] = it }
                            marks = withoutSelected()
                            append = false
                            reset++
                        },Modifier.weight(1f),enabled=!saving,singleLine=true,
                            label={ Text(Mark.entries[selected].label + "（可手填）") },
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),
                            keyboardActions=KeyboardActions(onDone={ focus.clearFocus() }))
                        FilterChip(append,{ append = !append; reset++ },label={ Text(if (append) "选下一段" else "追加选段") },
                            enabled=!saving && fields[selected].isNotEmpty(),modifier=Modifier.padding(start=8.dp))
                    }
                    if (pickup == null) {
                        Text("填取件地点或取件码即可。没有取件码时，桌面突出显示地点。",Modifier.padding(vertical=12.dp))
                    } else {
                        val preview = widgetText(pickup.code,pickup.station)
                        Text("桌面预览",Modifier.padding(top=12.dp),style=MaterialTheme.typography.labelMedium)
                        Text(preview.headline,style=MaterialTheme.typography.titleLarge,maxLines=2)
                        Text(preview.detail,maxLines=2)
                    }
                }
            }
            if (error) Text("保存失败，请重试",color=MaterialTheme.colorScheme.error)
            Button(onClick={ saving=true },enabled=!saving && pickup!=null,modifier=Modifier.fillMaxWidth()) {
                Text(if (saving) "正在添加" else "添加到待取件")
            }
        }
    }
}
