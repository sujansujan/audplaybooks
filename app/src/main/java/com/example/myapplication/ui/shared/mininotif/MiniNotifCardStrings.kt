package com.example.myapplication.ui.shared.mininotif

/**
 * Тексты раскрытых карточек mininotif (заголовок, подзаголовок, тег). Отдельным классом, а не в UiStrings:
 * у того почти исчерпан предел в 254 поля (за ним RELEASE падает с VerifyError).
 */
internal class MiniNotifCardStrings(private val ru: Boolean = false) {
    /** Облачная синхронизация закончилась (главная). */
    fun syncDone(titles: Int) = MiniNotifCard(
        title = "Synced",
        subtitle = "Titles in your collection: $titles",
        tag = "Cloud",
    )

    /** Плеер: первая стадия «ищем», пока видна пилюля. */
    val sourceSearching: String get() = "Looking for another source…"

    /** Плеер: сайт перестал отвечать, продолжаем с другого. */
    fun sourceSwitched(name: String) = MiniNotifCard(
        title = "The site stopped responding",
        subtitle = "Continuing from $name",
        tag = "Fallback",
    )

    /** Плеер: ни один сайт не отдаёт книгу. */
    val noSources: MiniNotifCard
        get() = MiniNotifCard(
            title = "No sources left",
            subtitle = "No site is serving this book right now",
        )

    /** Добавление и правка: сохранение не удалось. */
    fun saveFailed(message: String) = MiniNotifCard(
        title = "Couldn't save",
        subtitle = message,
    )

    /** Настройки: биометрия не настроена на устройстве. */
    val biometricsUnavailable: MiniNotifCard
        get() = MiniNotifCard(
            title = "Biometrics unavailable",
            subtitle = "Set up a fingerprint or face in your device settings",
        )

    /** Вход не удался. */
    fun loginFailed(message: String) = MiniNotifCard(
        title = "Sign-in failed",
        subtitle = message,
    )

    /** Письмо для сброса пароля отправлено. */
    fun resetSent(email: String) = MiniNotifCard(
        title = "Email sent",
        subtitle = "If the account exists, a reset link is on its way to $email",
    )

    /** Сброс пароля не удался. */
    fun resetFailed(message: String) = MiniNotifCard(
        title = "Couldn't reset the password",
        subtitle = message,
    )
}
