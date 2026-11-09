package app.companion.core.model

import kotlinx.serialization.Serializable

/** Уровень риска Сценария. `rank` задаёт порядок: чем больше, тем выше Уровень. */
@Serializable
enum class Level(val rank: Int) { GREEN(0), YELLOW(1), ORANGE(2), RED(3) }
