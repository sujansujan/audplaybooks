package com.example.myapplication.audiobooks.catalog

/**
 * Жанры каталога книг. Сервер отдаёт в карточке КЛЮЧИ (`detail.gen`: "scifi", "fantasy"…), а не строки: сырые теги
 * источников — смесь таксономии FantLab («Любой», «20 век») и библиотечных рубрик, и показывать их нельзя.
 * Названия — здесь, по языку; таблица зеркалит GENRE_NAMES из book-dictionary/v2/build/details.py, обе стороны
 * сверяются с book-dictionary/v2/tests/golden_genres.json (BookGenresTest).
 */
object BookGenres {
    /** ключ → (по-русски, по-английски). */
    internal val names: Map<String, Pair<String, String>> = mapOf(
        "scifi" to ("Science fiction" to "Science fiction"),
        "fantasy" to ("Fantasy" to "Fantasy"),
        "detective" to ("Detective" to "Detective"),
        "thriller" to ("Thriller" to "Thriller"),
        "horror" to ("Horror" to "Horror"),
        "historical" to ("Historical fiction" to "Historical fiction"),
        "romance" to ("Romance" to "Romance"),
        "adventure" to ("Adventure" to "Adventure"),
        "action" to ("Action" to "Action"),
        "psychological" to ("Psychological fiction" to "Psychological fiction"),
        "philosophical" to ("Philosophical fiction" to "Philosophical fiction"),
        "social" to ("Social fiction" to "Social fiction"),
        "realism" to ("Realism" to "Realism"),
        "magic_realism" to ("Magical realism" to "Magical realism"),
        "war" to ("War fiction" to "War fiction"),
        "humor" to ("Humor" to "Humor"),
        "satire" to ("Satire" to "Satire"),
        "fairy_tale" to ("Fairy tale" to "Fairy tale"),
        "children" to ("Children's" to "Children's"),
        "young_adult" to ("Young adult" to "Young adult"),
        "dystopia" to ("Dystopia" to "Dystopia"),
        "post_apocalypse" to ("Post-apocalyptic" to "Post-apocalyptic"),
        "alt_history" to ("Alternate history" to "Alternate history"),
        "mystic" to ("Mystic" to "Mystic"),
        "spy" to ("Spy fiction" to "Spy fiction"),
        "western" to ("Western" to "Western"),
        "litrpg" to ("LitRPG" to "LitRPG"),
        "classic" to ("Classics" to "Classics"),
        "nonfiction" to ("Non-fiction" to "Non-fiction"),
        "biography" to ("Biography & memoir" to "Biography & memoir"),
        "poetry" to ("Poetry" to "Poetry"),
        "drama" to ("Drama" to "Drama"),
        "essay" to ("Essay" to "Essay"),
        "short_stories" to ("Short stories" to "Short stories"),
        "comics" to ("Comics" to "Comics"),
    )

    fun label(key: String, english: Boolean): String? = names[key]?.second
}
