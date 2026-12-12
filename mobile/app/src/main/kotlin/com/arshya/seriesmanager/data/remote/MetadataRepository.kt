package com.arshya.seriesmanager.data.remote

import android.content.Context
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.MetadataProvider
import com.arshya.seriesmanager.data.model.MetadataResult
import com.arshya.seriesmanager.data.model.ParsedLink
import com.arshya.seriesmanager.data.model.SearchResultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

class MetadataRepository(
    private val context: Context,
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val yearPrefixRe = Regex("""^(\d{4})""")
    private val epPrefixRe = Regex("""^Episode\s+(\d+)\s*[-:]\s*(.+)$""", RegexOption.IGNORE_CASE)

    private fun getJson(url: String): JsonObject {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            return json.parseToJsonElement(body).jsonObject
        }
    }

    private fun postGraphQl(query: String, variables: JsonObject): JsonObject {
        val payload = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString().toRequestBody("application/json".toMediaType())

        val req = Request.Builder()
            .url("https://graphql.anilist.co")
            .post(payload)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            return json.parseToJsonElement(body).jsonObject
        }
    }

    suspend fun search(
        query: String,
        provider: MetadataProvider,
        omdbApiKey: String,
        mediaType: MediaType? = null,
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        when (provider) {
            MetadataProvider.OMDB -> searchOmdb(query, omdbApiKey, mediaType)
            MetadataProvider.ANILIST -> searchAniList(query)
            MetadataProvider.AUTO -> {
                if (omdbApiKey.isNotBlank()) searchOmdb(query, omdbApiKey, mediaType)
                else searchAniList(query)
            }
        }
    }

    suspend fun fetchMetadata(
        parsed: ParsedLink,
        provider: MetadataProvider,
        omdbApiKey: String,
        externalId: String? = null,
    ): Pair<MetadataResult?, String?> = withContext(Dispatchers.IO) {
        if (!externalId.isNullOrBlank()) {
            return@withContext when (provider) {
                MetadataProvider.OMDB -> fetchOmdbById(externalId, omdbApiKey, parsed.mediaType, parsed.season)
                MetadataProvider.ANILIST -> fetchAniListById(externalId.toIntOrNull() ?: -1, omdbApiKey, parsed.title)
                MetadataProvider.AUTO -> null to "No provider selected"
            }
        }

        when (provider) {
            MetadataProvider.ANILIST -> fetchAniListByTitle(parsed, omdbApiKey)
            MetadataProvider.OMDB -> fetchOmdbByTitle(parsed, omdbApiKey)
            MetadataProvider.AUTO -> {
                if (omdbApiKey.isNotBlank()) {
                    val (omdbRes, omdbErr) = fetchOmdbByTitle(parsed, omdbApiKey)
                    if (omdbRes != null) return@withContext omdbRes to null
                    val (aniRes, _) = fetchAniListByTitle(parsed, omdbApiKey)
                    if (aniRes != null && normalizeTitle(parsed.title) in normalizeTitle(aniRes.title)) {
                        return@withContext aniRes to null
                    }
                    return@withContext null to (omdbErr ?: "No match found for \"${parsed.title}\"")
                } else {
                    val (aniRes, _) = fetchAniListByTitle(parsed, omdbApiKey)
                    if (aniRes != null && normalizeTitle(parsed.title) in normalizeTitle(aniRes.title)) {
                        return@withContext aniRes to null
                    }
                    return@withContext null to "Configure an OMDb API key in Settings for movies & series."
                }
            }
        }
    }

    suspend fun cachePoster(posterUrl: String, mediaItemId: Long): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "posters").apply { mkdirs() }
            val ext = posterUrl.substringBefore('?').substringAfterLast('.', "jpg")
                .lowercase()
                .takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
            val dest = File(dir, "$mediaItemId.$ext")
            if (dest.exists() && dest.length() > 0L) return@runCatching dest.absolutePath

            val req = Request.Builder().url(posterUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val bytes = resp.body?.bytes() ?: return@runCatching null
                dest.writeBytes(bytes)
                dest.absolutePath
            }
        }.getOrNull()
    }

    private fun searchOmdb(
        query: String,
        apiKey: String,
        mediaType: MediaType?,
    ): List<SearchResultItem> {
        if (apiKey.isBlank()) error("OMDb API key is not configured in Settings.")
        val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder()
            .addQueryParameter("apikey", apiKey)
            .addQueryParameter("s", query.trim())
            .apply {
                if (mediaType != null) addQueryParameter("type", mediaType.value)
            }
            .build()

        val data = getJson(url.toString())
        if (data["Response"]?.jsonPrimitive?.contentOrNull != "True") return emptyList()
        val arr = data["Search"]?.jsonArray ?: return emptyList()

        return arr.mapNotNull { el ->
            val obj = el.jsonObject
            val rawType = obj["Type"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: return@mapNotNull null
            if (rawType != "movie" && rawType != "series") return@mapNotNull null
            val imdbId = obj["imdbID"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val type = if (rawType == "movie") MediaType.MOVIE else MediaType.SERIES
            val year = yearPrefixRe.find(obj["Year"]?.jsonPrimitive?.contentOrNull.orEmpty())
                ?.groupValues?.get(1)?.toIntOrNull()
            val poster = obj["Poster"]?.jsonPrimitive?.contentOrNull?.takeIf { it != "N/A" }

            SearchResultItem(
                provider = MetadataProvider.OMDB,
                externalId = imdbId,
                title = obj["Title"]?.jsonPrimitive?.contentOrNull ?: query,
                year = year,
                mediaType = type,
                category = if (type == MediaType.MOVIE) Category.MOVIE else Category.SERIES,
                posterUrl = poster,
            )
        }
    }

    private fun fetchOmdbById(
        imdbId: String,
        apiKey: String,
        mediaType: MediaType?,
        season: Int?,
    ): Pair<MetadataResult?, String?> {
        if (apiKey.isBlank()) return null to "OMDb API key is not configured in Settings."
        return runCatching {
            val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder()
                .addQueryParameter("apikey", apiKey)
                .addQueryParameter("i", imdbId)
                .build()
            val data = getJson(url.toString())
            if (data["Response"]?.jsonPrimitive?.contentOrNull != "True") {
                return@runCatching null to "OMDb entry not found."
            }
            val resolvedType = if (mediaType == MediaType.MOVIE || data["Type"]?.jsonPrimitive?.contentOrNull == "movie") {
                MediaType.MOVIE
            } else {
                MediaType.SERIES
            }
            buildOmdbMetadata(data, apiKey, resolvedType, season) to null
        }.getOrElse { null to "OMDb error: ${it.message}" }
    }

    private fun fetchOmdbByTitle(parsed: ParsedLink, apiKey: String): Pair<MetadataResult?, String?> {
        if (apiKey.isBlank()) return null to "OMDb API key is not configured in Settings."
        return runCatching {
            val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder()
                .addQueryParameter("apikey", apiKey)
                .addQueryParameter("t", parsed.title)
                .addQueryParameter("type", parsed.mediaType.value)
                .apply { if (parsed.year != null) addQueryParameter("y", parsed.year.toString()) }
                .build()
            var data = getJson(url.toString())
            if (data["Response"]?.jsonPrimitive?.contentOrNull != "True") {
                val results = searchOmdb(parsed.title, apiKey, parsed.mediaType)
                val top = results.firstOrNull() ?: return@runCatching null to "No OMDb match for \"${parsed.title}\""
                return@runCatching fetchOmdbById(top.externalId, apiKey, parsed.mediaType, parsed.season)
            }
            buildOmdbMetadata(data, apiKey, parsed.mediaType, parsed.season) to null
        }.getOrElse { null to "OMDb error: ${it.message}" }
    }

    private fun buildOmdbMetadata(
        data: JsonObject,
        apiKey: String,
        mediaType: MediaType,
        season: Int?,
    ): MetadataResult {
        val imdbId = data["imdbID"]?.jsonPrimitive?.contentOrNull
        val title = data["Title"]?.jsonPrimitive?.contentOrNull ?: "Unknown"
        val plot = data["Plot"]?.jsonPrimitive?.contentOrNull?.takeIf { it != "N/A" }.orEmpty()
        val poster = data["Poster"]?.jsonPrimitive?.contentOrNull?.takeIf { it != "N/A" }
        val genres = data["Genre"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
        val lang = data["Language"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
        val country = data["Country"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()

        val category = when {
            "animation" in genres -> if ("japanese" in lang || "japan" in country) Category.ANIME else Category.ANIMATION
            mediaType == MediaType.MOVIE -> Category.MOVIE
            else -> Category.SERIES
        }

        var epCount: Int? = null
        val epTitles = mutableMapOf<Int, String>()
        if (mediaType == MediaType.SERIES && season != null) {
            val seasonUrl = "https://www.omdbapi.com/".toHttpUrl().newBuilder()
                .addQueryParameter("apikey", apiKey)
                .apply {
                    if (!imdbId.isNullOrBlank()) addQueryParameter("i", imdbId)
                    else addQueryParameter("t", title)
                }
                .addQueryParameter("Season", season.toString())
                .build()
            val seasonData = runCatching { getJson(seasonUrl.toString()) }.getOrNull()
            if (seasonData?.get("Response")?.jsonPrimitive?.contentOrNull == "True") {
                val eps = seasonData["Episodes"]?.jsonArray
                eps?.forEach { el ->
                    val epObj = el.jsonObject
                    val epNum = epObj["Episode"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    val epTitle = epObj["Title"]?.jsonPrimitive?.contentOrNull?.takeIf { it != "N/A" }
                    if (epNum != null) {
                        epTitles[epNum] = epTitle ?: "Episode $epNum"
                    }
                }
                if (epTitles.isNotEmpty()) {
                    epCount = epTitles.keys.max()
                }
            }
        }

        return MetadataResult(
            title = title,
            overview = plot,
            category = category,
            posterUrl = poster,
            imdbId = imdbId,
            episodeCount = epCount,
            episodeTitles = epTitles,
        )
    }

    private fun searchAniList(query: String): List<SearchResultItem> {
        val gql = """
            query (${'$'}search: String) {
              Page(perPage: 10) {
                media(search: ${'$'}search, type: ANIME) {
                  id
                  title { english romaji }
                  format
                  seasonYear
                  description(asHtml: false)
                  episodes
                  coverImage { large }
                }
              }
            }
        """.trimIndent()
        val vars = buildJsonObject { put("search", query.trim()) }
        val root = postGraphQl(gql, vars)
        val arr = root["data"]?.jsonObject?.get("Page")?.jsonObject?.get("media")?.jsonArray ?: return emptyList()

        return arr.map { el ->
            val m = el.jsonObject
            val titles = m["title"]?.jsonObject
            val title = titles?.get("english")?.jsonPrimitive?.contentOrNull
                ?: titles?.get("romaji")?.jsonPrimitive?.contentOrNull
                ?: query
            val fmt = m["format"]?.jsonPrimitive?.contentOrNull?.uppercase().orEmpty()
            val type = if (fmt == "MOVIE") MediaType.MOVIE else MediaType.SERIES
            SearchResultItem(
                provider = MetadataProvider.ANILIST,
                externalId = m["id"]!!.jsonPrimitive.content,
                title = title,
                year = m["seasonYear"]?.jsonPrimitive?.intOrNull,
                mediaType = type,
                category = Category.ANIME,
                posterUrl = m["coverImage"]?.jsonObject?.get("large")?.jsonPrimitive?.contentOrNull,
                episodeCount = m["episodes"]?.jsonPrimitive?.intOrNull,
                overview = cleanHtml(m["description"]?.jsonPrimitive?.contentOrNull),
            )
        }
    }

    private suspend fun fetchAniListById(
        id: Int,
        omdbApiKey: String,
        fallbackTitle: String?,
    ): Pair<MetadataResult?, String?> {
        if (id <= 0) return null to "Invalid AniList ID"
        val gql = """
            query (${'$'}id: Int) {
              Media(id: ${'$'}id, type: ANIME) {
                id
                title { english romaji }
                format
                description(asHtml: false)
                episodes
                coverImage { large }
                streamingEpisodes { title }
              }
            }
        """.trimIndent()
        return runCatching {
            val root = postGraphQl(gql, buildJsonObject { put("id", id) })
            val media = root["data"]?.jsonObject?.get("Media")?.jsonObject
                ?: return@runCatching null to "AniList entry not found"
            var result = parseAniListMedia(media, fallbackTitle ?: "Unknown", isMovieOverride = null)
            result = enrichAniListTitles(result, fallbackTitle, omdbApiKey)
            result to null
        }.getOrElse { null to "AniList error: ${it.message}" }
    }

    private suspend fun fetchAniListByTitle(
        parsed: ParsedLink,
        omdbApiKey: String,
    ): Pair<MetadataResult?, String?> {
        val searchTitle = if (parsed.mediaType == MediaType.SERIES && (parsed.season ?: 1) > 1) {
            "${parsed.title} Season ${parsed.season}"
        } else {
            parsed.title
        }
        val gql = """
            query (${'$'}search: String, ${'$'}formatIn: [MediaFormat]) {
              Media(search: ${'$'}search, type: ANIME, format_in: ${'$'}formatIn) {
                id
                title { english romaji }
                format
                description(asHtml: false)
                episodes
                coverImage { large }
                streamingEpisodes { title }
              }
            }
        """.trimIndent()
        val vars = buildJsonObject {
            put("search", searchTitle)
            putJsonArray("formatIn") {
                if (parsed.mediaType == MediaType.MOVIE) {
                    add(kotlinx.serialization.json.JsonPrimitive("MOVIE"))
                } else {
                    add(kotlinx.serialization.json.JsonPrimitive("TV"))
                    add(kotlinx.serialization.json.JsonPrimitive("ONA"))
                    add(kotlinx.serialization.json.JsonPrimitive("OVA"))
                }
            }
        }
        return runCatching {
            val root = postGraphQl(gql, vars)
            val media = root["data"]?.jsonObject?.get("Media") as? JsonObject
                ?: return@runCatching null to "No anime match on AniList for \"${parsed.title}\""
            var result = parseAniListMedia(media, parsed.title, parsed.mediaType == MediaType.MOVIE)
            result = enrichAniListTitles(result, parsed.title, omdbApiKey)
            result to null
        }.getOrElse { null to "AniList error: ${it.message}" }
    }

    private fun parseAniListMedia(
        media: JsonObject,
        fallbackTitle: String,
        isMovieOverride: Boolean?,
    ): MetadataResult {
        val titles = media["title"]?.jsonObject
        val title = titles?.get("english")?.jsonPrimitive?.contentOrNull
            ?: titles?.get("romaji")?.jsonPrimitive?.contentOrNull
            ?: fallbackTitle
        val fmt = media["format"]?.jsonPrimitive?.contentOrNull?.uppercase().orEmpty()
        val isMovie = isMovieOverride ?: (fmt == "MOVIE")
        val epCount = if (isMovie) null else media["episodes"]?.jsonPrimitive?.intOrNull
        val streaming = if (isMovie) null else media["streamingEpisodes"] as? JsonArray
        val epTitles = extractStreamingTitles(streaming, epCount)

        return MetadataResult(
            title = title,
            overview = cleanHtml(media["description"]?.jsonPrimitive?.contentOrNull),
            category = Category.ANIME,
            posterUrl = media["coverImage"]?.jsonObject?.get("large")?.jsonPrimitive?.contentOrNull,
            episodeCount = epCount,
            episodeTitles = epTitles,
        )
    }

    private fun extractStreamingTitles(arr: JsonArray?, expectedCount: Int?): Map<Int, String> {
        if (arr == null || expectedCount == null || arr.size != expectedCount) return emptyMap()
        val out = mutableMapOf<Int, String>()
        arr.forEachIndexed { idx, el ->
            val raw = el.jsonObject["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val m = epPrefixRe.matchEntire(raw)
            val epNum = m?.groupValues?.get(1)?.toIntOrNull() ?: (idx + 1)
            val epTitle = (m?.groupValues?.get(2) ?: raw).trim()
            if (epTitle.isBlank() || epTitle.equals("Untitled", ignoreCase = true)) {
                return emptyMap()
            }
            out[epNum] = epTitle
        }
        return out
    }

    private suspend fun enrichAniListTitles(
        info: MetadataResult,
        fallbackTitle: String?,
        omdbApiKey: String,
    ): MetadataResult {
        val count = info.episodeCount ?: return info
        if (info.episodeTitles.isNotEmpty() || omdbApiKey.isBlank() || count <= 0) return info

        for (candidate in listOfNotNull(info.title, fallbackTitle).distinct()) {
            val titles = fetchOmdbFlattenedTitles(candidate, count, omdbApiKey)
            if (titles.isNotEmpty()) {
                return info.copy(episodeTitles = titles)
            }
        }
        return info
    }

    private suspend fun fetchOmdbFlattenedTitles(
        title: String,
        expectedCount: Int,
        apiKey: String,
    ): Map<Int, String> = coroutineScope {
        runCatching {
            val showUrl = "https://www.omdbapi.com/".toHttpUrl().newBuilder()
                .addQueryParameter("apikey", apiKey)
                .addQueryParameter("t", title)
                .addQueryParameter("type", "series")
                .build()
            val show = getJson(showUrl.toString())
            if (show["Response"]?.jsonPrimitive?.contentOrNull != "True") return@runCatching emptyMap()
            val imdbId = show["imdbID"]?.jsonPrimitive?.contentOrNull ?: return@runCatching emptyMap()
            val totalSeasons = show["totalSeasons"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()?.coerceAtMost(25)
                ?: return@runCatching emptyMap()

            val seasonObjs = (1..totalSeasons).map { s ->
                async(Dispatchers.IO) {
                    val sUrl = "https://www.omdbapi.com/".toHttpUrl().newBuilder()
                        .addQueryParameter("apikey", apiKey)
                        .addQueryParameter("i", imdbId)
                        .addQueryParameter("Season", s.toString())
                        .build()
                    runCatching { getJson(sUrl.toString()) }.getOrNull()
                }
            }.awaitAll()

            val result = mutableMapOf<Int, String>()
            var counter = 1
            for (sObj in seasonObjs) {
                if (sObj == null || sObj["Response"]?.jsonPrimitive?.contentOrNull != "True") continue
                val eps = sObj["Episodes"]?.jsonArray?.sortedBy {
                    it.jsonObject["Episode"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                } ?: continue
                for (ep in eps) {
                    if (counter > expectedCount) return@runCatching result
                    val epTitle = ep.jsonObject["Title"]?.jsonPrimitive?.contentOrNull?.takeIf { it != "N/A" }
                    if (!epTitle.isNullOrBlank()) result[counter] = epTitle
                    counter++
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun cleanHtml(raw: String?): String =
        raw.orEmpty().replace(Regex("<[^>]+>"), "").trim()

    private fun normalizeTitle(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }
}
