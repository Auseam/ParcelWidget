package io.github.auseam.parcelwidget

import org.junit.Assert.assertEquals
import org.junit.Test

class CampusPointTest {
    @Test fun pickupLabels() {
        for ((input, label) in mapOf("南苑公寓一楼顺丰服务点" to "南苑", "Ａ７教学楼旁" to "A7",
            "星苑 12 栋后门" to "星苑12栋", "b202服务点" to "B202", "示例村 238 栋" to "示例村238栋")) {
            val message = "【驿小哥】您的中通包裹已到${input}，请凭12-4-2586取件。"
            assertEquals("驿小哥  $label", PickupRules.parse(message).single().station)
        }
    }
    @Test fun unknownAndPartialNamesAreNotLocations() {
        for (text in listOf("A70", "B2020", "SA7", "示例村路口", "星苑栋", "星苑12345栋"))
            assertEquals(null, PickupRules.campusLocation(text))
        assertEquals("北门驿站", PickupRules.parse("【菜鸟】包裹已到北门驿站，取件码 B202").single().station)
        assertEquals("菜鸟  星苑3栋", PickupRules.parse("【菜鸟】原A7点关闭，包裹已到星苑3栋，取件码 A762").single().station)
        assertEquals("顺丰速运", PickupRules.parse("【顺丰速运】取件码 5728").single().station)
    }
}
