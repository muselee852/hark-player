package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeDnsTest {
    @Test fun readsIpv4AnswersOnly() {
        val ali = """{"Status":0,"Question":{"name":"a.workers.dev.","type":1},"Answer":[{"name":"a.workers.dev.","TTL":300,"type":1,"data":"104.21.42.42"},{"name":"x","type":5,"data":"cname.example."},{"name":"a","type":1,"TTL":300,"data":"172.67.156.25"}]}"""
        assertEquals(listOf("104.21.42.42", "172.67.156.25"), SafeDns.parseAnswers(ali))
        assertEquals(emptyList<String>(), SafeDns.parseAnswers("""{"Status":3}"""))
    }

    @Test fun onlyWorkersHostsUseDoh() {
        assertTrue(SafeDns.wantsDoh("jingxuan.runyue777.workers.dev"))
        assertFalse(SafeDns.wantsDoh("drive.quark.cn"))
    }

    @Test fun spotsTheFalseAddressesFromTheUserLog() {
        // 12-19 logs: workers.dev resolved to 31.13.82.33 and 2a03:2880:f11b:83:face:b00c:0:25de (Facebook).
        assertTrue(SafeDns.isPoisoned("31.13.82.33"))
        assertTrue(SafeDns.isPoisoned("2a03:2880:f11b:83:face:b00c:0:25de"))
        assertTrue(SafeDns.isPoisoned("157.240.7.20"))
        // Real Cloudflare / Quark addresses are fine.
        assertFalse(SafeDns.isPoisoned("104.21.42.42"))
        assertFalse(SafeDns.isPoisoned("172.67.156.25"))
        assertFalse(SafeDns.isPoisoned("31.14.0.1"))
        assertFalse(SafeDns.isPoisoned("2408:8459::1"))
    }
}
