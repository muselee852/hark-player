package com.muselee.harkplayer.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailMemoTest {
    private fun show(id: String) = Vod(id, "n$id", sources = listOf(PlaySource("s", emptyList())))

    @After fun tearDown() = DetailMemo.clear()

    @Test fun `second open gets the stored detail`() {
        val k = DetailMemo.key("site", "1")
        DetailMemo.put(k, show("1"))
        assertEquals("1", DetailMemo.get(k)?.id)
    }

    @Test fun `empty detail is not stored`() {
        val k = DetailMemo.key("site", "2")
        DetailMemo.put(k, Vod("2", "empty"))
        assertNull(DetailMemo.get(k))
    }

    @Test fun `least recently used dropped past the cap`() {
        for (i in 0..DetailMemo.MAX) DetailMemo.put(DetailMemo.key("s", "$i"), show("$i"))
        assertNull(DetailMemo.get(DetailMemo.key("s", "0")))
        assertEquals("1", DetailMemo.get(DetailMemo.key("s", "1"))?.id)
    }

    @Test fun `opening keeps it from being dropped`() {
        for (i in 0 until DetailMemo.MAX) DetailMemo.put(DetailMemo.key("s", "$i"), show("$i"))
        DetailMemo.get(DetailMemo.key("s", "0"))
        DetailMemo.put(DetailMemo.key("s", "new"), show("new"))
        assertEquals("0", DetailMemo.get(DetailMemo.key("s", "0"))?.id)
        assertNull(DetailMemo.get(DetailMemo.key("s", "1")))
    }
}
