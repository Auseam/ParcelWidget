package io.github.auseam.parcelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class SavedTemplate(val id: String, val rule: SmsTemplate)

internal class TemplateBook(context: Context) {
    private val prefs = context.getSharedPreferences("sms_templates", Context.MODE_PRIVATE)
    private var cachedJson: String? = null
    private var cached = emptyList<SavedTemplate>()

    @Synchronized fun list(): List<SavedTemplate> {
        val raw = prefs.getString("rules","[]") ?: "[]"
        if (raw != cachedJson) {
            val array = JSONArray(raw)
            cached = (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                val order = obj.getString("order").split(",").map(Mark::valueOf)
                val slots = obj.getJSONArray("slots")
                val fields = Mark.entries.map { m ->
                    val field = slots.getJSONArray(m.ordinal)
                    Slot(field.getString(0),field.getString(1),field.getString(2))
                }
                SavedTemplate(obj.getString("id"),SmsTemplate(obj.getString("name"),order,fields))
            }
            cachedJson = raw
        }
        return cached
    }

    @Synchronized fun save(id: String?, rule: SmsTemplate) {
        val others = list().filter { it.id != id && it.rule != rule }
        write(listOf(SavedTemplate(id ?: UUID.randomUUID().toString(),rule)) + others)
    }

    @Synchronized fun delete(id: String) = write(list().filter { it.id != id })

    private fun write(entries: List<SavedTemplate>) {
        val result = JSONArray()
        for ((id,rule) in entries) {
            val fields = JSONArray()
            for (f in rule.slots) fields.put(JSONArray(listOf(f.before,f.after,f.pattern)))
            result.put(JSONObject().put("id",id).put("name",rule.name)
                .put("order",rule.order.joinToString(","){ it.name }).put("slots",fields))
        }
        check(prefs.edit().putString("rules",result.toString()).commit()) { "模板保存失败，请重试" }
    }
}
