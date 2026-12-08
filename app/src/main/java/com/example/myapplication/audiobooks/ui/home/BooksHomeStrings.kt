package com.example.myapplication.audiobooks.ui.home

import com.example.myapplication.network.AppLanguage

data class BooksHomeStrings(
    val title: String,
    val inProgress: (Int) -> String,
    val thisWeek: (String) -> String,
    val subtitleEmpty: String,
    val continueListening: String,
    val resume: String,
    val showcaseTitle: String,
    val showcaseSubtitle: String,
    val updated: (String) -> String,
    val justNow: String,
    val minutesAgo: (Int) -> String,
    val hoursAgo: (Int) -> String,
    val daysAgo: (Int) -> String,
    val bestOnShelf: String,
    val all: String,
    val listen: String,
    val narrations: (Int) -> String,
    val notFoundYet: String,
    val restricted: String,
    val unavailable: String,
    val chapter: (Int) -> String,
    val left: (String) -> String,
    val hours: String,
    val minutes: String,
    val books: (Int) -> String,
    val addFolder: String,
    val loading: String,
    val preparing: String,
    val favorite: String,
    val shelfFailed: String,
    val close: String,
    val adding: String,
    val unknownAuthor: String,
)

fun booksHomeStrings(language: AppLanguage): BooksHomeStrings = BooksHomeStrings(
    title = "Books",
    inProgress = { n -> if (n == 1) "1 book in progress" else "$n books in progress" },
    thisWeek = { "This week: $it" },
    subtitleEmpty = "Find your next story",
    continueListening = "Continue",
    resume = "Resume",
    showcaseTitle = "Recommended",
    showcaseSubtitle = "Picked for you",
    updated = { "updated $it" },
    justNow = "just now",
    minutesAgo = { "$it min ago" },
    hoursAgo = { "$it h ago" },
    daysAgo = { "$it d ago" },
    bestOnShelf = "Top on this shelf",
    all = "All",
    listen = "Listen",
    narrations = { n -> if (n == 1) "1 narration" else "$n narrations" },
    notFoundYet = "Not found at sources yet",
    restricted = "Unavailable at the rights holder's request",
    unavailable = "The source is not responding",
    chapter = { "Chapter $it" },
    left = { "$it left" },
    hours = "h",
    minutes = "min",
    books = { n -> if (n == 1) "1 book" else "$n books" },
    addFolder = "Add a folder with books",
    adding = "Adding books…",
    unknownAuthor = "Unknown author",
    loading = "Loading the shelf…",
    preparing = "Preparing the book…",
    favorite = "Favourite",
    shelfFailed = "The source did not answer · tap to retry",
    close = "Close",
)

fun BooksHomeStrings.duration(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    return when {
        h > 0 && m > 0 -> "$h $hours $m $minutes"
        h > 0 -> "$h $hours"
        else -> "${m.coerceAtLeast(1)} $minutes"
    }
}

fun BooksHomeStrings.ago(elapsedMs: Long): String {
    val min = (elapsedMs / 60_000).toInt()
    return when {
        min < 1 -> justNow
        min < 60 -> minutesAgo(min)
        min < 24 * 60 -> hoursAgo(min / 60)
        else -> daysAgo(min / (24 * 60))
    }
}
