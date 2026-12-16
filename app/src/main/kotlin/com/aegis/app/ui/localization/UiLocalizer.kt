package com.aegis.app.ui.localization

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale

data class AppLanguageOption(
    val tag: String,
    val flag: String,
    val nativeName: String,
    val shortBadge: String,
)

val SUPPORTED_APP_LANGUAGES = listOf(
    AppLanguageOption(tag = "id", flag = "🇮🇩", nativeName = "Indonesia", shortBadge = "ID"),
    AppLanguageOption(tag = "en", flag = "🇺🇸", nativeName = "English", shortBadge = "EN"),
    AppLanguageOption(tag = "zh-CN", flag = "🇨🇳", nativeName = "简体中文", shortBadge = "中文"),
    AppLanguageOption(tag = "es", flag = "🇪🇸", nativeName = "Español", shortBadge = "ES"),
    AppLanguageOption(tag = "hi", flag = "🇮🇳", nativeName = "हिन्दी", shortBadge = "हि"),
    AppLanguageOption(tag = "ar", flag = "🇸🇦", nativeName = "العربية", shortBadge = "ع"),
    AppLanguageOption(tag = "pt-BR", flag = "🇧🇷", nativeName = "Português (Brasil)", shortBadge = "PT"),
)

fun currentAppLanguageTag(): String {
    val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
    if (tags.isBlank()) return ""
    val primary = tags.substringBefore(",").trim().lowercase(Locale.ROOT)
    return normalizeSupportedTag(primary) ?: ""
}

fun activeLanguageShortBadge(): String {
    val code = resolveActiveLanguageCode()
    return SUPPORTED_APP_LANGUAGES.firstOrNull { it.tag == code }?.shortBadge ?: "ID"
}

private fun normalizeSupportedTag(raw: String): String? {
    val clean = raw.trim().lowercase(Locale.ROOT)
    return when {
        clean.startsWith("id") || clean.startsWith("in") -> "id"
        clean.startsWith("en") -> "en"
        clean.startsWith("zh") -> "zh-CN"
        clean.startsWith("es") -> "es"
        clean.startsWith("hi") -> "hi"
        clean.startsWith("ar") -> "ar"
        clean.startsWith("pt") -> "pt-BR"
        else -> null
    }
}

private fun resolveActiveLocale(): Locale {
    val appLocales = AppCompatDelegate.getApplicationLocales()
    return if (!appLocales.isEmpty) {
        appLocales.get(0) ?: Locale.getDefault()
    } else {
        Locale.getDefault()
    }
}

fun resolveActiveLanguageCode(locale: Locale = resolveActiveLocale()): String {
    val lang = locale.language.lowercase(Locale.ROOT)
    return when (lang) {
        "id", "in" -> "id"
        "en" -> "en"
        "zh" -> "zh-CN"
        "es" -> "es"
        "hi" -> "hi"
        "ar" -> "ar"
        "pt" -> "pt-BR"
        else -> "id"
    }
}

/**
 * Resolves a UI string from the default Indonesian source text into the active app language.
 * Missing keys fall back to the default Indonesian source text.
 */
fun translateText(source: String, locale: Locale = resolveActiveLocale()): String {
    return when (resolveActiveLanguageCode(locale)) {
        "id" -> source
        "en" -> englishTranslations[source] ?: source
        "zh-CN" -> chineseSimplifiedTranslations[source] ?: source
        "es" -> spanishTranslations[source] ?: source
        "hi" -> hindiTranslations[source] ?: source
        "ar" -> arabicTranslations[source] ?: source
        "pt-BR" -> portugueseBrazilTranslations[source] ?: source
        else -> source
    }
}

fun translateFormat(sourceTemplate: String, vararg args: Any): String {
    val locale = resolveActiveLocale()
    val pattern = translateText(sourceTemplate, locale)
    return try {
        String.format(locale, pattern, *args)
    } catch (_: Exception) {
        String.format(Locale.US, sourceTemplate, *args)
    }
}

@Composable
fun uiText(source: String): String {
    // Reading LocalConfiguration ensures recomposition on locale configuration changes
    LocalConfiguration.current
    return translateText(source)
}

@Composable
fun uiFormat(sourceTemplate: String, vararg args: Any): String {
    LocalConfiguration.current
    return translateFormat(sourceTemplate, *args)
}
