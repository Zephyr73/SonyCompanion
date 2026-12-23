package com.sonycompanion.app.settings

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Immutable
data class ReleaseChangelogSection(
    val title: String,
    val items: ImmutableList<String>,
)

@Immutable
data class FormattedReleaseSummary(
    val sections: ImmutableList<ReleaseChangelogSection>,
    val hasMoreOnGitHub: Boolean,
)

/**
 * Distills Markdown release notes (from CHANGELOG.md or GitHub --generate-notes) into
 * concise, user-facing feature highlights while stripping developer jargon and sub-bullets.
 */
object ReleaseNotesFormatter {

    private const val SECTION_NEW = "What's New"
    private const val SECTION_IMPROVEMENTS = "Improvements"
    private const val SECTION_FIXES = "Fixes"
    private const val SECTION_HIGHLIGHTS = "Highlights"

    private val sectionOrder = listOf(
        SECTION_NEW,
        SECTION_IMPROVEMENTS,
        SECTION_FIXES,
        SECTION_HIGHLIGHTS,
    )

    private val headingRegex = Regex("^#{1,4}\\s+(.+?)\\s*$")
    private val indentedBulletRegex = Regex("^\\s+[-*]\\s+")
    private val boldBulletRegex = Regex("^\\*\\*(.+?)\\*\\*(?:\\s*:\\s*(.*))?$")
    private val generatedBySuffixRegex = Regex("\\s+by\\s+@[\\w-]+\\s+in\\s+https?://\\S+\\s*$", RegexOption.IGNORE_CASE)
    private val conventionalPrefixRegex = Regex(
        "^(feat|fix|ui|perf|docs|chore|ci|test|refactor)(?:\\([^)]*\\))?!?:\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val devPrefixRegex = Regex("^(chore|ci|test|refactor|docs)(?:\\([^)]*\\))?!?:\\s*", RegexOption.IGNORE_CASE)
    private val markdownLinkRegex = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val bareUrlRegex = Regex("https?://\\S+")
    private val parentheticalRegex = Regex("\\s*\\(([^()]*)\\)")
    private val hexLiteralRegex = Regex("0x[0-9A-Fa-f]+")
    private val fileExtensionRegex = Regex("\\.(kt|pro|yml|yaml|xml|json|gradle|kts)\\b", RegexOption.IGNORE_CASE)
    private val multiSpaceRegex = Regex("\\s{2,}")
    private val trailingPunctuationRegex = Regex("[\\s:—–-]+$")

    private val internalKeywords = listOf(
        "unit test",
        "smoke test",
        "jacoco",
        "detekt",
        "static analysis",
        "codebase hardening",
        "decomposition",
        "compose stability",
        "strong skipping",
        "dispatcher",
        "strictmode",
        "proguard",
        "r8 ",
        "foss metadata",
        "legal notices",
        "receiver hardening",
        "monotonic clock",
        "lint hygiene",
        "modularization",
        "controller refactor",
        "ui thread hygiene",
        "transport deduplication",
        "root navigation split",
        "build pipeline",
        "convention plugin",
        "dead code",
        "checksum",
        "gradle",
    )

    private data class ParsedItem(
        val section: String,
        val headline: String,
        val isTechnical: Boolean,
    )

    fun summarizeForUsers(
        rawMarkdown: String,
        maxItemsPerSection: Int = 6,
    ): FormattedReleaseSummary {
        if (rawMarkdown.isBlank()) {
            return FormattedReleaseSummary(
                sections = emptyList<ReleaseChangelogSection>().toImmutableList(),
                hasMoreOnGitHub = false,
            )
        }

        val parsed = mutableListOf<ParsedItem>()
        var currentSection = SECTION_HIGHLIGHTS
        var omittedDetails = false

        for (rawLine in rawMarkdown.lineSequence()) {
            val line = rawLine.trimEnd()
            if (line.isBlank()) continue
            val trimmed = line.trim()
            if (trimmed.startsWith("**Full Changelog**:", ignoreCase = true)) {
                omittedDetails = true
                continue
            }

            val headingMatch = headingRegex.matchEntire(trimmed)
            if (headingMatch != null) {
                currentSection = mapSectionTitle(headingMatch.groupValues[1])
                continue
            }

            if (indentedBulletRegex.containsMatchIn(line)) {
                omittedDetails = true
                continue
            }

            if (line.startsWith("- ") || line.startsWith("* ")) {
                val content = line.substring(2).trim()
                val (headline, wasTechnical, hadDetails) = cleanBulletContent(content)
                if (hadDetails) omittedDetails = true
                if (headline.isNotBlank()) {
                    parsed += ParsedItem(currentSection, headline, wasTechnical)
                }
            }
        }

        if (parsed.isEmpty()) {
            return FormattedReleaseSummary(
                sections = emptyList<ReleaseChangelogSection>().toImmutableList(),
                hasMoreOnGitHub = omittedDetails,
            )
        }

        val userFacing = parsed.filterNot { it.isTechnical }
        val effectiveItems = if (userFacing.isNotEmpty()) {
            if (userFacing.size < parsed.size) omittedDetails = true
            userFacing
        } else {
            parsed
        }

        val grouped = effectiveItems.groupBy { it.section }
        val sections = buildList {
            for (title in sectionOrder) {
                val unique = grouped[title].orEmpty()
                    .map { it.headline }
                    .distinctBy { it.lowercase() }
                if (unique.isEmpty()) continue
                if (unique.size > maxItemsPerSection) omittedDetails = true
                add(
                    ReleaseChangelogSection(
                        title = title,
                        items = unique.take(maxItemsPerSection).toImmutableList(),
                    ),
                )
            }
        }

        return FormattedReleaseSummary(
            sections = sections.toImmutableList(),
            hasMoreOnGitHub = omittedDetails,
        )
    }

    private fun mapSectionTitle(rawHeading: String): String {
        val lower = rawHeading.lowercase()
        return when {
            lower.contains("what's changed") -> SECTION_HIGHLIGHTS
            lower.contains("added") || lower.contains("new") || lower.contains("feature") -> SECTION_NEW
            lower.contains("changed") || lower.contains("improv") || lower.contains("updated") -> SECTION_IMPROVEMENTS
            lower.contains("fixed") || lower.contains("fix") || lower.contains("bug") -> SECTION_FIXES
            else -> SECTION_HIGHLIGHTS
        }
    }

    private fun cleanBulletContent(content: String): Triple<String, Boolean, Boolean> {
        val boldMatch = boldBulletRegex.matchEntire(content)
        val isDevPrefix = boldMatch == null && devPrefixRegex.containsMatchIn(content)
        val hadDetails = boldMatch != null && !boldMatch.groupValues[2].isBlank()

        var text = if (boldMatch != null) {
            boldMatch.groupValues[1].trim()
        } else {
            content
                .replace(generatedBySuffixRegex, "")
                .replace(conventionalPrefixRegex, "")
        }

        text = text.replace(markdownLinkRegex, "$1")
        text = text.replace(bareUrlRegex, "")
        text = parentheticalRegex.replace(text) { match ->
            val inner = match.groupValues[1]
            if (isDeveloperParenthetical(inner)) "" else match.value
        }
        text = text
            .replace("`", "")
            .replace("**", "")
            .replace("*", "")
            .replace(multiSpaceRegex, " ")
            .replace(trailingPunctuationRegex, "")
            .trim()

        if (boldMatch == null && text.isNotEmpty() && text[0].isLowerCase()) {
            text = text[0].uppercaseChar() + text.substring(1)
        }

        val lower = text.lowercase()
        val isTechnical = isDevPrefix || internalKeywords.any { lower.contains(it) }
        return Triple(text, isTechnical, hadDetails)
    }

    private fun isDeveloperParenthetical(inner: String): Boolean =
        inner.contains('`') ||
            hexLiteralRegex.containsMatchIn(inner) ||
            fileExtensionRegex.containsMatchIn(inner)
}
