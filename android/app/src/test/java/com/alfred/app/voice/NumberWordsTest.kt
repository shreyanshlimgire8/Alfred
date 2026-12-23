package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class NumberWordsTest {
    @Test
    fun wholeNumbers() {
        assertEquals("zero", NumberWords.speak("0"))
        assertEquals("forty two", NumberWords.speak("42"))
        assertEquals("one hundred and five", NumberWords.speak("105"))
        assertEquals("one thousand two hundred and thirty four", NumberWords.speak("1,234"))
        assertEquals("three million", NumberWords.speak("3,000,000"))
    }

    @Test
    fun decimalsPercentAndOrdinals() {
        assertEquals("zero point five", NumberWords.speak("0.5"))
        assertEquals("twelve point seven five percent", NumberWords.speak("12.75%"))
        assertEquals("twenty first", NumberWords.speak("21st"))
        assertEquals("third", NumberWords.speak("3rd"))
        assertEquals("twelfth", NumberWords.speak("12th"))
        assertEquals("twentieth", NumberWords.speak("20th"))
    }

    @Test
    fun yearsAndPhoneNumbers() {
        assertEquals("twenty twenty six", NumberWords.speak("2026"))
        assertEquals("nineteen ninety nine", NumberWords.speak("1999"))
        assertEquals("fifteen hundred", NumberWords.speak("1500"))
        assertEquals("two thousand five", NumberWords.speak("2005"))
        assertEquals("nine eight seven six five four three two one zero", NumberWords.speak("9876543210"))
    }

    @Test
    fun timesAndMoney() {
        assertEquals("three o clock", NumberWords.speak("3:00"))
        assertEquals("three oh five P M", NumberWords.speak("3:05 pm"))
        assertEquals("ten thirty A M", NumberWords.speak("10:30am"))
        assertEquals("five hundred dollars", NumberWords.speak("$500"))
        assertEquals("ten rupees", NumberWords.speak("\u20B910"))
    }

    @Test
    fun versionsAndSymbols() {
        assertEquals("version two dot zero dot three", NumberWords.speak("version 2.0.3"))
        assertEquals("tea and coffee plus milk", NumberWords.speak("tea & coffee + milk"))
        assertEquals("nothing to change here", NumberWords.speak("nothing to change here"))
    }
}
