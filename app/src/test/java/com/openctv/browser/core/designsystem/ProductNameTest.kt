package com.openctv.browser.core.designsystem

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/** Le produit s'appelle Reach : l'ancien nom ne doit plus rien atteindre de ce que lit l'utilisateur (ou un serveur). */
class ProductNameTest {

    private val sourceSets = File("src").listFiles().orEmpty().filterNot { it.name.startsWith("test") }

    private fun filesEndingWith(suffix: String): List<File> =
        sourceSets.flatMap { set -> set.walk().filter { it.isFile && it.name.endsWith(suffix) }.toList() }

    @Test
    fun `Given every resource of the app When the user reads a label or a message Then none of them names OpenCTV`() {
        val resources = filesEndingWith(".xml")

        val offending = resources.flatMap { file ->
            file.readText()
                .replace(XmlComment, "")
                .lines()
                // Les noms de thèmes gardent l'ancien nom : personne ne les lit.
                .map { it.replace("Theme.OpenCTV", "") }
                .filter { OldName.containsMatchIn(it) && !CodeIdentifier.containsMatchIn(it) }
                .map { "${file.path} : ${it.trim()}" }
        }

        assertThat(resources.map { it.name }).contains("strings.xml")
        assertThat(offending).isEmpty()
    }

    @Test
    fun `Given the texts written in the code When one is shown or sent to a server Then none of them names OpenCTV`() {
        val sources = filesEndingWith(".kt")

        val offending = sources.flatMap { file ->
            file.readLines()
                .filter { line -> StringLiteral.findAll(line).any { "OpenCTV" in it.value } }
                .map { "${file.path} : ${it.trim()}" }
        }

        assertThat(sources).isNotEmpty()
        assertThat(offending).isEmpty()
    }

    private companion object {
        val OldName = Regex("openctv", RegexOption.IGNORE_CASE)

        /** Nom de classe ou de package dans le manifeste. */
        val CodeIdentifier = Regex("""android:name="(\.OpenCtv|com\.openctv\.)""")
        val XmlComment = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        val StringLiteral = Regex("\"(\\\\.|[^\"\\\\])*\"")
    }
}
