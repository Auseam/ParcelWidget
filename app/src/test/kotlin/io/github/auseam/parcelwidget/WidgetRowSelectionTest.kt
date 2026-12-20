package io.github.auseam.parcelwidget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetRowSelectionTest {
    private val short = ParcelRow(1, "1234", "北门", 1)
    private val second = ParcelRow(2, "5678", "北门", 2)
    private val long = ParcelRow(3, "2-1-3086", "北门", 3)

    @Test fun oneOffAcceptsLocationOrFreeFormCode() {
        assertEquals(null,oneOffPickup("京东"," ",""))
        assertEquals(null,oneOffPickup("","柜".repeat(81),""))
        assertEquals(Pickup("蓝袋","京东  G栋 柜旁",null),oneOffPickup(" 京东 ","G栋  柜旁","蓝袋"))
        assertEquals(WidgetText("G栋柜旁","无取件码"),widgetText("","G栋柜旁"))
        assertEquals(Pickup("A","手动添加",null),oneOffPickup("","","A"))
    }

    @Test fun codeOutsideCapacityDoesNotHideShortRows() {
        assertEquals(listOf(short, second), visibleWidgetRows(listOf(short, second, long), 2, true))
    }

    @Test fun narrowWidgetPreservesOrderAndGivesLeadingLongCodeSpace() {
        assertEquals(listOf(short, second), visibleWidgetRows(listOf(short, second, long), 3, true))
        assertEquals(listOf(long), visibleWidgetRows(listOf(long, short, second), 3, true))
        assertEquals(listOf(long, short), visibleWidgetRows(listOf(long, short, second), 2, false))
    }
}
