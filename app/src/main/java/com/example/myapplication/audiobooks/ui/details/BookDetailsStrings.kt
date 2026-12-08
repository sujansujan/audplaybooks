package com.example.myapplication.audiobooks.ui.details

import com.example.myapplication.network.AppLanguage

/** Строки страницы книги. */
data class BookDetailsStrings(
    val listen: String,
    val resume: String,
    val chapters: String,
    val details: String,
    val information: String,
    val narrations: String,
    val description: String,
    val showMore: String,
    val showLess: String,
    val moreByAuthor: String,
    val rating: String,
    val duration: String,
    val chapterCount: String,
    val year: String,
    val genre: String,
    val narrator: String,
    val author: String,
    val series: String,
    val narrationCount: String,
    val source: String,
    /** Подпись источника у книги из своей папки. */
    val localSource: String,
    val original: String,
    val firstPublished: String,
    val chaptersN: (Int) -> String,
    val narrationsN: (Int) -> String,
    val chapterN: (Int) -> String,
    val left: (String) -> String,
    val hours: String,
    val minutes: String,
    val loading: String,
    val loadFailed: String,
    val retry: String,
    val restricted: String,
    val launchFailed: String,
    val favorite: String,
    val back: String,
    val nowListening: String,
)

fun bookDetailsStrings(language: AppLanguage): BookDetailsStrings = BookDetailsStrings(
    listen = "Listen",
    resume = "Resume",
    chapters = "Chapters",
    details = "Details",
    information = "Information",
    narrations = "Narrations",
    description = "Description",
    showMore = "Show more",
    showLess = "Show less",
    moreByAuthor = "More by the author",
    rating = "Rating",
    duration = "Length",
    chapterCount = "Chapters",
    year = "Year",
    genre = "Genre",
    narrator = "Narrated by",
    author = "Author",
    series = "Series",
    narrationCount = "Narrations",
    source = "Source",
    localSource = "Folder on this device",
    original = "Original",
    firstPublished = "First published",
    chaptersN = { n -> if (n == 1) "1 chapter" else "$n chapters" },
    narrationsN = { n -> if (n == 1) "1 narration" else "$n narrations" },
    chapterN = { "Chapter $it" },
    left = { "$it left" },
    hours = "h",
    minutes = "min",
    loading = "Loading the book…",
    loadFailed = "Could not load the book",
    retry = "Retry",
    restricted = "Unavailable at the rights holder's request",
    launchFailed = "The source is not responding",
    favorite = "Favourite",
    back = "Back",
    nowListening = "now",
)

internal fun BookDetailsStrings.formatDuration(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    return when {
        h > 0 && m > 0 -> "$h $hours $m $minutes"
        h > 0 -> "$h $hours"
        else -> "${m.coerceAtLeast(1)} $minutes"
    }
}
