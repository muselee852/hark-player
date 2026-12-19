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
}
