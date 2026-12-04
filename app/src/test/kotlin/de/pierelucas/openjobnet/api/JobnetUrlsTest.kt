package de.pierelucas.openjobnet.api

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JobnetUrlsTest {
    @Test
    fun onlyHttpsJobnetHostsAreTrusted() {
        assertTrue(isJobnetUrl("https://applicant.jobnews.info/ad/1"))
        assertTrue(isJobnetUrl("https://job-server.net/x"))
        assertTrue(isJobnetUrl("https://chat.job-server.net/x"))
        assertTrue(isJobnetUrl("https://www.meinjob-kreis-kleve.de/x"))
        assertTrue(isJobnetUrl("HTTPS://JOB-SERVER.NET/x"))
    }

    @Test
    fun foreignAndInsecureUrlsAreNotTrusted() {
        assertFalse(isJobnetUrl("https://example.com/x"))
        assertFalse(isJobnetUrl("https://jobnews.info.evil.example/x"))
        assertFalse(isJobnetUrl("https://eviljob-server.net/x"))
        assertFalse(isJobnetUrl("http://job-server.net/x"))
        assertFalse(isJobnetUrl("javascript:alert(1)"))
        assertFalse(isJobnetUrl(""))
    }
}
