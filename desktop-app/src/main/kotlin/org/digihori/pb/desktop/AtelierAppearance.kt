package org.digihori.pb.desktop

import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

internal enum class AtelierMode {
    Compact, Development;

    fun label(language: AtelierText): String = when (this) {
        Compact -> language("コンパクトモード", "Compact Mode")
        Development -> language("開発モード", "Development Mode")
    }
}

internal enum class AtelierLanguage {
    System, Japanese, English;

    fun text(locale: Locale = Locale.getDefault(Locale.Category.DISPLAY)): AtelierText =
        AtelierText(this == Japanese || (this == System && locale.language == Locale.JAPANESE.language))

    fun label(text: AtelierText): String = when (this) {
        System -> text("OS設定に従う", "Follow System")
        Japanese -> "日本語"
        English -> "English"
    }
}

internal data class AtelierText(private val japanese: Boolean) {
    operator fun invoke(ja: String, en: String): String = if (japanese) ja else en
}

internal val LocalAtelierText = staticCompositionLocalOf { AtelierLanguage.System.text() }
