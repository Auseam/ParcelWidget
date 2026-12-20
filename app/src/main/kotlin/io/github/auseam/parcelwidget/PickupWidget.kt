package io.github.auseam.parcelwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import kotlin.math.roundToInt

internal fun visibleWidgetRows(rows: List<ParcelRow>, capacity: Int, narrow: Boolean): List<ParcelRow> {
    val candidates = rows.take(capacity)
    val firstLong = if (narrow) candidates.indexOfFirst { it.widgetText().headline.length > 6 } else -1
    return if (firstLong < 0) candidates else candidates.take(firstLong.coerceAtLeast(1))
}

open class PickupWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAsync(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = updateAsync(context)
    private fun updateAsync(context: Context) {
        val app = context.applicationContext
        val pending = goAsync()
        ParcelWork.arrivals.execute {
            try {
                refresh(app)
            } finally { pending.finish() }
        }
    }
    companion object {
        @Synchronized fun refresh(context: Context, retryOnFailure: Boolean = true): Boolean {
            val success = try {
                publish(context)
            } catch (_: RuntimeException) {
                false
            }
            if (!success) {
                Log.w("ParcelWidget","Widget update interrupted")
                if (retryOnFailure) InboxChanges.redrawSoon(context)
            }
            return success
        }

        private fun publish(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val providers = listOf(PickupWidget::class.java, TallWidget::class.java)
            val ids = providers.flatMap { manager.getAppWidgetIds(ComponentName(context,it)).toList() }
            if (ids.isEmpty()) return true
            val data = ParcelStore.get(context).widgetData()
            val prefs = context.options()
            val color = if(prefs.getBoolean("darkText",false)) Color.rgb(26,31,40) else Color.WHITE
            val opacity = prefs.getInt("opacity",45).coerceIn(0,100)
            val intent = Intent(context,MainActivity::class.java).setAction(MainActivity.OPEN_PENDING)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val tap = PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
            fun render(id: Int) {
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(if(landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,110)
                val height = options.getInt(if(landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,50)
                val narrow = width / scale < 68
                val capacity = when {
                    height / scale >= 150 -> 3
                    height / scale >= 104 -> 2
                    else -> 1
                }
                val shown = visibleWidgetRows(data.rows, capacity, narrow)
                val remaining = data.total - shown.size
                val views = RemoteViews(context.packageName,R.layout.pickup_widget)
                views.setInt(R.id.pickup_background,"setImageAlpha",(opacity * 2.55f).roundToInt())
                views.setImageViewResource(R.id.pickup_background,if(color==Color.WHITE) R.drawable.pickup_background_dark else R.drawable.pickup_background_light)
                val title = when {
                    data.total == 0 -> "暂无待取件"
                    remaining == 0 -> "待取 ${data.total}"
                    narrow -> "待取${data.total}\n+${remaining}"
                    else -> "待取 ${data.total} · +${remaining}"
                }
                views.setTextViewText(R.id.pickup_total,title)
                views.setTextColor(R.id.pickup_total,color)
                val codeIds = intArrayOf(R.id.pickup_first,R.id.pickup_second,R.id.pickup_third)
                val labelIds = intArrayOf(R.id.pickup_first_label,R.id.pickup_second_label,R.id.pickup_third_label)
                for ((index,viewId) in codeIds.withIndex()) {
                    val item=shown.getOrNull(index)
                    views.setViewVisibility(viewId, if(item==null) View.GONE else View.VISIBLE)
                    views.setViewVisibility(labelIds[index], if (item == null) View.GONE else View.VISIBLE)
                    if(item!=null){
                        val display = item.widgetText()
                        views.setTextViewText(labelIds[index],display.detail)
                        views.setTextColor(labelIds[index],color)
                        // The Launcher measures this TextView. Common numeric codes stay
                        // on one line; long or mixed codes may use the extra row height.
                        val shortDigits = item.code.length <= 6 && item.code.all(Char::isDigit)
                        val lines = if (item.code.isNotBlank() && shortDigits && width / scale >= 30) 1 else 3
                        views.setInt(viewId, "setMaxLines", lines)
                        views.setTextViewText(viewId,display.headline)
                        views.setTextColor(viewId,color)
                    }
                }
                views.setOnClickPendingIntent(R.id.pickup_card,tap)
                manager.updateAppWidget(id,views)
            }
            var success = true
            for (id in ids) {
                try { render(id) } catch (_: RuntimeException) { success = false }
            }
            return success
        }
    }
}

class TallWidget : PickupWidget()
