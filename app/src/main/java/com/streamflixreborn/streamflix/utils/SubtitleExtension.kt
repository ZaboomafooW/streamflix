package com.streamflixreborn.streamflix.utils

internal fun subtitleExtension(location: String): String =
    location.substringBefore('#').substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
