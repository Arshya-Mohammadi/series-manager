package com.arshya.seriesmanager

import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.domain.LinkParser
import com.arshya.seriesmanager.domain.formatBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkParserTest {

    @Test
    fun parseSeriesDirectUrl() {
        val url = "https://dl4.indllserver.info/Series/Attck.On.Titan/S01/720p.x265/Attack.on.Titan.S01E01.720p.BluRay.10bit.x265.Cleo-ZarFilm.mkv?md5=4Cn_ufmeAxJ-dPr3ibqyyQ&u=1361375&expires=1796911416"
        val parsed = LinkParser.parseMediaUrl(url)
        assertEquals("Attack on Titan", parsed.title)
        assertEquals(MediaType.SERIES, parsed.mediaType)
        assertEquals(1, parsed.season)
        assertEquals(1, parsed.episode)
        assertEquals("Attack.on.Titan.S01E01.720p.BluRay.10bit.x265.Cleo-ZarFilm.mkv", parsed.filename)
    }

    @Test
    fun parseQueryParamFilenameUrl() {
        val url = "https://fj-ios.com/pages/dl.php?a=d&i=3567648630-35054-578900&f=Dogulwang.S01E01.720p.WEB-DL.Farsi.Sub.Film2Media.mkv"
        val parsed = LinkParser.parseMediaUrl(url)
        assertEquals("Dogulwang", parsed.title)
        assertEquals(MediaType.SERIES, parsed.mediaType)
        assertEquals(1, parsed.season)
        assertEquals(1, parsed.episode)
        assertEquals("Dogulwang.S01E01.720p.WEB-DL.Farsi.Sub.Film2Media.mkv", parsed.filename)
    }

    @Test
    fun parseMovieUrlWithYear() {
        val url = "https://cdn.example.com/Movies/Inception.2010.1080p.BluRay.x264.mkv"
        val parsed = LinkParser.parseMediaUrl(url)
        assertEquals("Inception", parsed.title)
        assertEquals(MediaType.MOVIE, parsed.mediaType)
        assertEquals(2010, parsed.year)
        assertNull(parsed.season)
        assertNull(parsed.episode)
    }

    @Test
    fun parseLocalFilenameFromParentSeasonFolder() {
        val parsed = LinkParser.parseLocalFilename(
            filename = "E04.mkv",
            parentFolderName = "Season 02",
            grandParentFolderName = "Breaking.Bad.2008",
            uriString = "content://tree/123",
        )
        assertEquals("Breaking Bad", parsed.title)
        assertEquals(MediaType.SERIES, parsed.mediaType)
        assertEquals(2, parsed.season)
        assertEquals(4, parsed.episode)
        assertEquals(2008, parsed.year)
    }

    @Test
    fun generateEpisodeUrlsPreservesPaddingAndQuery() {
        val sample = "https://fj-ios.com/pages/dl.php?a=d&f=Show.S02E01.720p.mkv"
        val generated = LinkParser.generateEpisodeUrls(sample, 12)
        assertEquals(12, generated.size)
        assertEquals("https://fj-ios.com/pages/dl.php?a=d&f=Show.S02E01.720p.mkv", generated[0].second)
        assertEquals("https://fj-ios.com/pages/dl.php?a=d&f=Show.S02E12.720p.mkv", generated[11].second)
    }

    @Test
    fun calculateByteRangesCoversExactTotalBytes() {
        val total = 10_000_000L
        val ranges = LinkParser.calculateByteRanges(total, 4)
        assertEquals(4, ranges.size)
        assertEquals(0L, ranges.first().first)
        assertEquals(total - 1L, ranges.last().second)
        for (i in 0 until ranges.lastIndex) {
            assertEquals(ranges[i].second + 1L, ranges[i + 1].first)
        }
    }

    @Test
    fun calculateByteRangesRespectsSmallFileMinimum() {
        val ranges = LinkParser.calculateByteRanges(50_000L, 4)
        assertEquals(1, ranges.size)
        assertEquals(0L to 49_999L, ranges[0])
    }

    @Test
    fun buildRelativeSubdirAndSanitize() {
        assertEquals(
            "SeriesManager/Anime/Attack_on Titan/Season 01",
            LinkParser.buildRelativeSubdir(Category.ANIME, "Attack:on Titan", MediaType.SERIES, 1, 2013),
        )
        assertEquals(
            "SeriesManager/Movies/Dune (2021)",
            LinkParser.buildRelativeSubdir(Category.MOVIE, "Dune", MediaType.MOVIE, null, 2021),
        )
        assertEquals("1.5 MB", formatBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun generateWildcardEpisodeUrlsPaddedAndUnpadded() {
        val padded = LinkParser.generateWildcardEpisodeUrls(
            "https://cdn.example.com/Anime.Ep.*.720p.mkv",
            startEpisode = 1,
            endEpisode = 12,
            zeroPad = true,
        )
        assertEquals(12, padded.size)
        assertEquals("https://cdn.example.com/Anime.Ep.01.720p.mkv", padded[0].second)
        assertEquals("https://cdn.example.com/Anime.Ep.12.720p.mkv", padded[11].second)

        val unpadded = LinkParser.generateWildcardEpisodeUrls(
            "https://cdn.example.com/ep-*.mkv",
            startEpisode = 9,
            endEpisode = 11,
            zeroPad = false,
        )
        assertEquals("https://cdn.example.com/ep-9.mkv", unpadded[0].second)
        assertEquals("https://cdn.example.com/ep-11.mkv", unpadded[2].second)
    }
}
