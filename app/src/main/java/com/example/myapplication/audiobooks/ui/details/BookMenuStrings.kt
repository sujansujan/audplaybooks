package com.example.myapplication.audiobooks.ui.details

import com.example.myapplication.network.AppLanguage

/** Строки меню «⋯» страницы книги и его шторок: автор и чтец, обложка. */
data class BookMenuStrings(
    val more: String,
    val markListened: String,
    val markNotListened: String,
    val changeCover: String,
    val editPeople: String,
    val wrongSource: String,
    // Автор и чтец
    val peopleTitle: String,
    val peopleHint: String,
    val authorField: String,
    val narratorField: String,
    val swap: String,
    val save: String,
    val cancel: String,
    // Обложка
    val coverTitle: String,
    val coverHint: String,
    val coverSearchPlaceholder: String,
    val coverFromGallery: String,
    val coverEmpty: String,
    // Сообщения
    val peopleSaved: String,
    val listenedMarked: String,
    val listenedCleared: String,
    val coverChanged: String,
    val coverImported: String,
    val coverImportedLocal: String,
    val coverFailed: String,
    val noOtherSource: String,
    val switchedSource: (String) -> String,
)

fun bookMenuStrings(language: AppLanguage): BookMenuStrings = BookMenuStrings(
    more = "More",
    markListened = "Mark as listened",
    markNotListened = "Mark as not listened",
    changeCover = "Change cover",
    editPeople = "Author and narrator",
    wrongSource = "Wrong source",
    peopleTitle = "Author and narrator",
    peopleHint = "Sites sometimes swap them. Fix the names and the book moves to the right author's shelf. Separate several names with commas.",
    authorField = "Author",
    narratorField = "Narrator",
    swap = "Swap",
    save = "Save",
    cancel = "Cancel",
    coverTitle = "Book cover",
    coverHint = "Pick one. If the right one is missing, search with your own query, for example the English title.",
    coverSearchPlaceholder = "Title to search for",
    coverFromGallery = "From gallery",
    coverEmpty = "No covers found. Try another query or pick a file",
    peopleSaved = "Saved",
    listenedMarked = "Marked as listened",
    listenedCleared = "Mark removed",
    coverChanged = "Cover replaced",
    coverImported = "Cover uploaded",
    coverImportedLocal = "Cover saved on this device only",
    coverFailed = "Could not change the cover",
    noOtherSource = "No other source for this book",
    switchedSource = { "Opened this book on another site: $it" },
)
