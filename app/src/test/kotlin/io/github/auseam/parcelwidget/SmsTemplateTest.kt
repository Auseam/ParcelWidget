package io.github.auseam.parcelwidget

import org.junit.Assert.*
import org.junit.Test

class SmsTemplateTest {
    private val sample = "【星桥】送达星苑5栋，架位A2-351，请自取。"
    private fun learn(body: String, company: String, place: String, code: String): SmsTemplate {
        val text=templateText(body)
        val ranges=Mark.entries.zip(listOf(company,place,code)).associate { (field,value) ->
            val i=text.indexOf(value)
            field to (i until i+value.length)
        }
        return SmsTemplate.learn(text,ranges)
    }
    private fun read(rule: SmsTemplate,body: String) = PickupRules.parseWithTemplates(body,listOf(SavedTemplate("fixture",rule)))
    @Test fun changedFloorAndCodeComeFromNewMessage() {
        val rule=learn(sample,"星桥","星苑5栋","A2-351")
        assertTrue(PickupRules.parse(sample).isEmpty())
        for (floor in listOf(4,12)) {
            val item=read(rule,sample.replace("5栋","${floor}栋").replace("A2-351","B14-6208")).single()
            assertEquals("星桥  星苑${floor}栋",item.station)
            assertEquals("B14-6208",item.code)
        }
        assertFalse(rule.toString().contains("351"))
    }
    @Test fun sameLocationSlotAcceptsAnotherNamedStation() {
        val rule=learn(sample.replace("星苑5栋","南苑"),"星桥","南苑","A2-351")
        assertEquals("星桥  北苑",read(rule,sample.replace("星苑5栋","北苑")).single().station)
    }
    @Test fun anotherCompanyAndSecurityMessagesAreNotClaimed() {
        val rule=learn(sample,"星桥","星苑5栋","A2-351")
        assertTrue(read(rule,sample.replace("星桥","飞羽")).isEmpty())
        assertTrue(read(rule,"【星桥】您的寄件业务已结束。转发："+sample.replace("星桥","飞羽")).isEmpty())
        assertTrue(read(rule,sample+"验证码1234").isEmpty())
        assertTrue(runCatching{learn(sample,"星桥","星苑5栋","351")}.isFailure)
    }
    @Test fun anotherExplicitPickupIsPreservedAlongsideTheTemplate() {
        val rule=learn(sample,"星桥","星苑5栋","A2-351")
        val both=read(rule,sample+"另一个包裹取件码8866。")
        assertEquals(setOf("A2-351","8866"),both.map { it.code }.toSet())
    }
    @Test fun codeMayPrecedeCompanyAndPlace() {
        val text="架号7712。星桥通知，送达示例村17栋。"
        val rule=learn(text,"星桥","示例村17栋","7712")
        val item=read(rule,text.replace("7712","83415").replace("17栋","3栋")).single()
        assertEquals("83415",item.code)
        assertEquals("星桥  示例村3栋",item.station)
    }
}
