package com.nuvio.app.features.streams

internal fun sourceLanguageLabel(code: String): String = when(code) {
    "" -> "All languages"
    "?" -> "Unknown"
    "multi" -> "Multi-audio"
    "en" -> "English"
    "hi" -> "Hindi"
    "ja" -> "Japanese"
    "ko" -> "Korean"
    "ta" -> "Tamil"
    "te" -> "Telugu"
    "gu" -> "Gujarati"
    "bn" -> "Bengali"
    "mr" -> "Marathi"
    "ml" -> "Malayalam"
    "kn" -> "Kannada"
    "zh" -> "Chinese"
    "es" -> "Spanish"
    "fr" -> "French"
    "de" -> "German"
    "it" -> "Italian"
    "pt" -> "Portuguese"
    "ru" -> "Russian"
    "ar" -> "Arabic"
    else -> code.uppercase()
}
