package app.companion.di

import javax.inject.Qualifier

/** Область процесса: живёт столько же, сколько приложение; сбой одной задачи не отменяет остальные. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope
