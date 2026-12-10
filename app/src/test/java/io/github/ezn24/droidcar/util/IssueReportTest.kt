package io.github.ezn24.droidcar.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueReportTest {
    @Test
    fun connectionLinkFillsTheFormFields() {
        val url =
            IssueReport.url(
                IssueReport.Kind.CONNECTION,
                IssueReport.Fields(
                    protocol = IssueReport.protocolLabel("ANDROID_AUTO"),
                    car = "Toyota RAV4",
                    phone = "Samsung SM-S9280, Android 17",
                    version = "1.46.270",
                    logNote = "pasted below",
                ),
            )
        assertTrue(url, url.startsWith("https://github.com/ezn24/DroidCar/issues/new?template=connection.yml&"))
        assertTrue(url, url.contains("title=%5BConnection%5D%20Toyota%20RAV4%3A%20"))
        assertTrue(url, url.contains("protocol=Android%20Auto"))
        assertTrue(url, url.contains("version=1.46.270"))
        assertTrue(url, url.contains("log=pasted%20below"))
        assertFalse(url, url.contains("+"))
    }

    @Test
    fun blankFieldsAreLeftOut() {
        val url = IssueReport.url(IssueReport.Kind.BUG, IssueReport.Fields(phone = "Pixel 9, Android 16"))
        assertEquals("https://github.com/ezn24/DroidCar/issues/new?template=bug.yml&phone=Pixel%209%2C%20Android%2016", url)
    }

    @Test
    fun featureLinkCarriesNoLog() {
        val url = IssueReport.url(IssueReport.Kind.FEATURE, IssueReport.Fields(car = "Audi A4", logNote = "x"))
        assertEquals("https://github.com/ezn24/DroidCar/issues/new?template=feature.yml&car=Audi%20A4", url)
    }

    @Test
    fun chineseTextIsEncoded() {
        val url = IssueReport.url(IssueReport.Kind.BUG, IssueReport.Fields(logNote = "日志"))
        assertTrue(url, url.endsWith("log=%E6%97%A5%E5%BF%97"))
    }

    @Test
    fun anExportedLogGoesIntoTheFileField() {
        val url = IssueReport.url(IssueReport.Kind.CONNECTION, IssueReport.Fields(logNote = "file", logIsFile = true))
        assertTrue(url, url.contains("log_file=file"))
        assertTrue(url, !url.contains("&log=") && !url.contains("?log="))
    }
}
