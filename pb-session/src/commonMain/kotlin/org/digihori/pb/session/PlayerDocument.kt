package org.digihori.pb.session

import org.intellij.markdown.flavours.commonmark.CommonMarkFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser

/** Renders the bundled Player documents. Verbatim license texts are kept in separate files. */
object PlayerDocument {
    fun markdownToHtml(markdown: String): String {
        val source = markdown.replace("\r\n", "\n").replace("\r", "\n")
        val flavour = CommonMarkFlavourDescriptor()
        val document = MarkdownParser(flavour).buildMarkdownTreeFromString(source)
        return HtmlGenerator(source, document, flavour).generateHtml()
    }

    fun licenseMarkdown(document: String, mit: String, apache: String): String =
        "$document\n\n## MIT License\n\n${quote(mit)}\n\n## Apache License 2.0\n\n${quote(apache)}"

    private fun quote(license: String): String = license.trim().lines().joinToString("\n") { "> $it" }
}
