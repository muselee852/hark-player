package com.muselee.harkplayer.spider

import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlRuleTest {
    private val html = """
        <html><body>
          <ul class="list">
            <li><a href="/v/1.html" title="一"><img data-original="/p/1.jpg"></a><span class="note">更新至1集<i>HD</i></span></li>
            <li><a href="/v/2.html" title="二"><img data-original="https://img.example.com/2.jpg"></a><span class="note">完结</span></li>
            <li><a href="magnet:?xt=abc" title="三"></a><div class="bg" style="background-image:url('/p/3.jpg')"></div></li>
          </ul>
        </body></html>
    """

    @Test
    fun pdfaReturnsOuterHtmlOfEveryMatch() {
        val items = HtmlRule.pdfa(html, ".list&&li")
        assertEquals(3, items.size)
        assertEquals("一", HtmlRule.pdfh(items[0], "a&&title"))
    }

    @Test
    fun pdfhTakesFirstMatchTextHtmlAndAttributes() {
        assertEquals("/v/1.html", HtmlRule.pdfh(html, ".list&&li&&a&&href"))
        assertEquals("更新至1集HD", HtmlRule.pdfh(html, ".note&&Text"))
        assertEquals("完结", HtmlRule.pdfh(html, ".list li:eq(1)&&.note&&Text"))
        assertEquals("完结", HtmlRule.pdfh(html, ".note:eq(-1)&&Text"))
        assertEquals("", HtmlRule.pdfh(html, ".missing&&Text"))
    }

    @Test
    fun excludeRemovesChildrenBeforeText() {
        assertEquals("更新至1集", HtmlRule.pdfh(html, ".note--i&&Text"))
    }

    @Test
    fun pdJoinsUrlAttributesWithBaseButKeepsSpecialAndAbsoluteOnes() {
        val base = "https://site.example.com/list/"
        assertEquals("https://site.example.com/v/1.html", HtmlRule.pdfh(html, "li&&a&&href", base))
        assertEquals("https://site.example.com/p/1.jpg", HtmlRule.pdfh(html, "li&&img&&data-original", base))
        assertEquals("https://img.example.com/2.jpg", HtmlRule.pdfh(html, "li:eq(1)&&img&&data-original", base))
        assertEquals("magnet:?xt=abc", HtmlRule.pdfh(html, "li:eq(2)&&a&&href", base))
        assertEquals("https://site.example.com/p/3.jpg", HtmlRule.pdfh(html, ".bg&&style", base))
    }

    @Test
    fun attributeAlternatives() {
        assertEquals("/p/1.jpg", HtmlRule.pdfh(html, "li&&img&&src||data-original"))
    }

    @Test
    fun jqueryFirstLastButCssPseudoClassesKept() {
        assertEquals("完结", HtmlRule.pdfh(html, ".note:last&&Text"))
        assertEquals("/v/2.html", HtmlRule.pdfh(html, "li:nth-child(2)&&a&&href"))
        assertEquals("一", HtmlRule.pdfh(html, "li:first-child&&a&&title"))
    }

    @Test
    fun bodyTextShortcut() {
        assertEquals(true, HtmlRule.pdfh(html, "body&&Text").startsWith("更新至1集"))
    }
}
