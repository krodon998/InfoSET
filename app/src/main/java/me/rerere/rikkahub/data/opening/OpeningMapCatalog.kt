package me.rerere.rikkahub.data.opening

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class OpeningMap(val id: String, val name: String, val environments: List<OpeningEnvironment>) {
    init { require(environments.isNotEmpty()) }
    fun fit(env: OpeningEnvironment) = env.takeIf { it in environments }
        ?: environments.firstOrNull { it.weather == env.weather } ?: environments.first()
}

@Serializable
private data class MapDefinition(val name: String, val environments: List<List<String>>)

class OpeningMapCatalog(val maps: List<OpeningMap>) {
    init { require(maps.isNotEmpty()) }

    fun preferred(id: String?) = maps.firstOrNull { it.id == id } ?: maps.first()

    companion object {
        fun read(json: String): OpeningMapCatalog {
            val definitions = Json.decodeFromString<Map<String, MapDefinition>>(json)
            return OpeningMapCatalog(definitions.map { (id, definition) ->
                val pairs = definition.environments.map { pair ->
                    require(pair.size == 2)
                    requireNotNull(OpeningEnvironment.find(pair[0], pair[1])) { "Unknown environment on $id: $pair" }
                }
                require(pairs.size == pairs.distinct().size)
                OpeningMap(id, definition.name, pairs)
            })
        }
    }
}
