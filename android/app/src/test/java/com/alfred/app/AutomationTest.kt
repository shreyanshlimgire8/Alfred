package com.alfred.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AutomationTest {
    @Test
    fun weekdayRuleSkipsTheWeekend() {
        val rule = Automation.parseTimed("every 7:00 weekdays: brief me")!!
        assertEquals("brief me", rule.request)
        // 1 January 2027 is a Friday.
        assertEquals(LocalDateTime.of(2027, 1, 4, 7, 0), Automation.next(rule, LocalDateTime.of(2027, 1, 1, 8, 0)))
    }

    @Test
    fun settingUpARoutineSendsNoPhoneData() {
        assertTrue(PhoneContext.isSetup("Every day at 8pm, summarise my notifications"))
        assertTrue(PhoneContext.isSetup("Every weekday at 7, brief me"))
        assertFalse(PhoneContext.isSetup("read my notifications"))
        assertFalse(PhoneContext.isSetup("give me my daily briefing"))
    }

    @Test
    fun otherFactsAreNotRules() {
        assertNull(Automation.parseTimed("I like tea every 7:00"))
        assertNull(Automation.parseTimed("every 25:00 daily: x"))
    }
}
