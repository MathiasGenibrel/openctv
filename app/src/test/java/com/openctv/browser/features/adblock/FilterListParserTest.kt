package com.openctv.browser.features.adblock

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.features.adblock.data.FilterListParser
import org.junit.Test

class FilterListParserTest {

    @Test
    fun `Given an EasyList with comments and cosmetic rules When parsed Then only network rules are kept`() {
        val list = """
            [Adblock Plus 2.0]
            ! Title: EasyList
            example.com##.banner
            example.com#@#.banner
            ||ads.example.com^
            @@||ok.example.com^
        """.trimIndent()

        val filters = FilterListParser.parse(list)

        assertThat(filters.size).isEqualTo(2)
        assertThat(filters.rulesFor("ads.example.com")!!.single().isException).isFalse()
        assertThat(filters.rulesFor("ok.example.com")!!.single().isException).isTrue()
    }

    @Test
    fun `Given invalid or unsupported lines When parsed Then they are ignored without failing`() {
        val list = listOf(
            "||", "||^", "||bad domain^", "||a..b^", "||.a.com^", "||a.com.^", "@@||^", "||\$third-party", "||*.example.com^", "|http://x.com|",
            "/regex/", "||example.com/path/ad.js", "||example.com^\$script", "||example.com^\$domain=",
            "@@", "\$", "||ok.example.com^",
        ).joinToString("\n")

        val filters = FilterListParser.parse(list)

        assertThat(filters.size).isEqualTo(1)
        assertThat(filters.rulesFor("ok.example.com")).isNotNull()
    }

    @Test
    fun `Given options When parsed Then third-party and domain constraints are kept`() {
        val rule = FilterListParser.parseLine("||Ads.Example.com^\$third-party,domain=a.com|~b.a.com")!!

        assertThat(rule.domain).isEqualTo("ads.example.com")
        assertThat(rule.thirdPartyOnly).isTrue()
        assertThat(rule.includePageDomains).containsExactly("a.com")
        assertThat(rule.excludePageDomains).containsExactly("b.a.com")
    }

    @Test
    fun `Given an exception with options When parsed Then its domain and its options are both kept`() {
        val rule = FilterListParser.parseLine(" @@||CDN.example.com^\$~third-party,important ")!!

        assertThat(rule.domain).isEqualTo("cdn.example.com")
        assertThat(rule.isException).isTrue()
        assertThat(rule.firstPartyOnly).isTrue()
        assertThat(rule.includePageDomains).isEmpty()
    }

    @Test
    fun `Given several rules on the same domain When parsed Then all of them are kept in the list order`() {
        val list = "||ads.example.com^\$domain=a.com\n||other.example.com^\n||ads.example.com^\$third-party\n@@||ads.example.com^\$domain=b.com"

        val rules = FilterListParser.parse(list).rulesFor("ads.example.com")!!

        assertThat(rules.map { it.includePageDomains }).containsExactly(setOf("a.com"), emptySet<String>(), setOf("b.com")).inOrder()
        assertThat(rules.map { it.isException }).containsExactly(false, false, true).inOrder()
    }

    @Test
    fun `Given an empty content When parsed Then the filters are empty`() {
        assertThat(FilterListParser.parse("").isEmpty).isTrue()
    }

    @Test
    fun `Given popup rules When parsed Then they are kept apart from the request rules`() {
        val list = """
            ||ads.example.com^
            ||popads.example^${'$'}popup
            ||popads3p.example^${'$'}popup,third-party
            ||popdoc.example^${'$'}document,popup
            @@||login.example^${'$'}popup
        """.trimIndent()

        val filters = FilterListParser.parse(list)

        assertThat(filters.size).isEqualTo(1)
        assertThat(filters.rulesFor("popads.example")).isNull()
        assertThat(filters.popupRulesFor("ads.example.com")).isNull()
        assertThat(filters.popupRulesFor("popads.example")!!.single().isException).isFalse()
        assertThat(filters.popupRulesFor("popads3p.example")!!.single().thirdPartyOnly).isTrue()
        assertThat(filters.popupRulesFor("popdoc.example")).isNotNull()
        assertThat(filters.popupRulesFor("login.example")!!.single().isException).isTrue()
    }

    @Test
    fun `Given rules that aim at any page or at a path When parsed Then they are ignored`() {
        val list = "||site.example^\$document\n||shop.example/go/\$popup\n||site.example^\$popup,script"

        assertThat(FilterListParser.parse(list).isEmpty).isTrue()
    }
}
