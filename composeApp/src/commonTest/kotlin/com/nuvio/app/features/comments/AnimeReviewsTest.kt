package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import com.nuvio.app.features.trakt.TraktCommentsRepository
import com.nuvio.app.features.translation.CommentTranslationSettings
import com.nuvio.app.features.translation.CommentTranslations
import com.nuvio.app.features.translation.LanguagePair
import com.nuvio.app.features.translation.OnDeviceTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimeReviewsTest {

    private fun meta(
        id: String,
        type: String = "series",
        genres: List<String> = emptyList(),
        imdbId: String? = null,
    ) = MetaDetails(
        id = id,
        type = type,
        name = "Test Title",
        imdbId = imdbId,
        genres = genres,
    )

    @Test
    fun externalIdKindsAreToldApartAndImdbIsPreferredOverTmdb() {
        assertEquals(MediaExternalId.Kitsu(7442), AnimeIdResolver.parseExternalId(meta("kitsu:7442")))
        assertEquals(MediaExternalId.MyAnimeList(16498), AnimeIdResolver.parseExternalId(meta("mal:16498")))
        assertEquals(MediaExternalId.AniList(16498), AnimeIdResolver.parseExternalId(meta("anilist:16498")))
        assertEquals(MediaExternalId.Imdb("tt2560140"), AnimeIdResolver.parseExternalId(meta("tt2560140")))
        assertEquals(MediaExternalId.Tmdb(1429), AnimeIdResolver.parseExternalId(meta("tmdb:1429")))

        // When both TMDB and IMDb are present, IMDb comes first and TMDB is the fallback.
        assertEquals(
            listOf(MediaExternalId.Imdb("tt2560140"), MediaExternalId.Tmdb(1429)),
            AnimeIdResolver.parseExternalIds(meta("tmdb:1429", imdbId = "tt2560140")),
        )

        // R3 bug fix: Kitsu / MAL / AniList numbers must NEVER be treated as TMDB ids by Trakt.
        assertNull(TraktCommentsRepository.resolveTmdbCandidate(meta("kitsu:7442")))
        assertNull(TraktCommentsRepository.resolveTmdbCandidate(meta("mal:16498")))
        assertNull(TraktCommentsRepository.resolveTmdbCandidate(meta("anilist:16498")))
        assertEquals(1429, TraktCommentsRepository.resolveTmdbCandidate(meta("tmdb:1429")))
        assertEquals(1429, TraktCommentsRepository.resolveTmdbCandidate(meta("1429")))
        assertEquals("show", TraktCommentsRepository.resolveCommentsType(meta("tt2560140", type = "anime"))?.apiValue)
    }

    @Test
    fun animeEligibilityMatchesR4() {
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("kitsu:7442", type = "series")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("mal:16498", type = "series")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("anilist:16498", type = "series")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("tt2560140", type = "anime")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("tt2560140", type = "series", genres = listOf("Action", "Animation"))))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("tt2560140", type = "movie", genres = listOf("Anime"))))
        assertFalse(AnimeIdResolver.isAnimeCandidate(meta("tt0133093", type = "movie", genres = listOf("Action", "Sci-Fi"))))
    }

    @Test
    fun tmdbSeasonLinksNeverMatchFilmsAndRealFilmMatches() {
        // Real ARM shape for themoviedb?id=1429 (Attack on Titan TV show; TMDB movie 1429 is "25th Hour").
        val aotEntries = listOf(
            ArmEntry(anilist = 16498, myanimelist = 16498, imdb = "tt2560140", themoviedb = 1429, media = "TV", tmdbSeason = 1),
            ArmEntry(anilist = 20958, myanimelist = 25777, imdb = "tt2560140", themoviedb = 1429, media = "TV", tmdbSeason = 2),
            ArmEntry(anilist = 100465, myanimelist = 36702, imdb = "tt7941892", themoviedb = 1429, media = "MOVIE", tmdbSeason = 0),
            ArmEntry(anilist = 99999, myanimelist = 99999, imdb = "tt2560140", themoviedb = 1429, media = "SPECIAL", tmdbSeason = 4),
        )

        // TMDB movie 1429 ("25th Hour") must get NOTHING from Attack on Titan's season-0 movie entry.
        val tmdbMovie1429 = AnimeIdResolver.selectArmEntries(aotEntries, isMovie = true, externalId = MediaExternalId.Tmdb(1429))
        assertTrue(tmdbMovie1429.isEmpty())

        // TMDB series 1429 gets S1 & S2 TV entries, excluding MOVIE and SPECIAL.
        val tmdbSeries1429 = AnimeIdResolver.selectArmEntries(aotEntries, isMovie = false, externalId = MediaExternalId.Tmdb(1429))
        assertEquals(listOf(16498, 20958), tmdbSeries1429.map { it.anilist })

        // Real TMDB film 378064 (Demon Slayer: Mugen Train) has media=MOVIE and tmdbSeason=null.
        val mugenTrain = listOf(
            ArmEntry(anilist = 112151, myanimelist = 40456, imdb = "tt11032374", themoviedb = 378064, media = "MOVIE", tmdbSeason = null),
        )
        assertEquals(
            listOf(112151),
            AnimeIdResolver.selectArmEntries(mugenTrain, isMovie = true, externalId = MediaExternalId.Tmdb(378064)).map { it.anilist },
        )
        // Same TMDB number as a series must not match a seasonless film.
        assertTrue(
            AnimeIdResolver.selectArmEntries(mugenTrain, isMovie = false, externalId = MediaExternalId.Tmdb(378064)).isEmpty(),
        )
    }

    @Test
    fun imdbDropsMismatchedEntriesAndDirectAnimeIdsAreNotFilteredByKind() {
        val imdbEntries = listOf(
            ArmEntry(anilist = 1, myanimelist = 1, imdb = "tt0213338", media = "TV"),
            ArmEntry(anilist = 5, myanimelist = 5, imdb = "tt0275277", media = "MOVIE"),
        )
        val forImdb = AnimeIdResolver.selectArmEntries(imdbEntries, isMovie = false, externalId = MediaExternalId.Imdb("tt0213338"))
        assertEquals(listOf(1), forImdb.map { it.anilist })

        // Direct Kitsu/MAL/AniList id for an OVA offered as "movie" is kept as-is.
        val ovaEntry = listOf(ArmEntry(anilist = 44, myanimelist = 44, kitsu = 26, media = "OVA"))
        assertEquals(
            listOf(44),
            AnimeIdResolver.selectArmEntries(ovaEntry, isMovie = true, externalId = MediaExternalId.Kitsu(26)).map { it.anilist },
        )
    }

    @Test
    fun failedArmLookupIsNotCachedSoRetrySucceeds() = runTest {
        AnimeIdResolver.clearCache()
        var attempts = 0
        val testMeta = meta("kitsu:7442", type = "anime")

        assertFailsWith<IllegalStateException> {
            AnimeIdResolver.resolve(testMeta) {
                attempts++
                throw IllegalStateException("ARM temporary 503")
            }
        }
        assertEquals(1, attempts)

        val resolved = AnimeIdResolver.resolve(testMeta) {
            attempts++
            """{"anilist":16498,"myanimelist":16498,"kitsu":7442,"imdb":"tt2560140","media":"TV"}"""
        }
        assertEquals(2, attempts)
        assertEquals(listOf(16498), resolved.anilistIds)
        assertEquals("tt2560140", resolved.traktImdbId(isMovie = false))
        assertNull(resolved.traktImdbId(isMovie = true))
        AnimeIdResolver.clearCache()
    }

    @Test
    fun aniListCleaningPreservesHeartsDecodesDoubleEntitiesAndEmojiAndDetectsErrors() {
        val raw = """
            # Great Show
            ~~~Centered Title~~~
            img220(https://example.com/pic.png)
            youtube(https://youtu.be/abc)
            I <3 this show &amp;rsquo;s cast > everyone else &#128293; <b>bold</b>
            ~!The hero wins at the end.!~

            Second paragraph here.
        """.trimIndent()

        val cleaned = AniListReviewsSource.cleanAniListReviewBody(raw)
        assertTrue(cleaned.containsInlineSpoilers)
        assertTrue(cleaned.text.contains("I <3 this show ’s cast > everyone else 🔥 bold"))
        assertFalse(cleaned.text.contains("img220"))
        assertFalse(cleaned.text.contains("~~~"))
        assertFalse(cleaned.text.contains("~!"))
        assertTrue(cleaned.text.contains("\n\nSecond paragraph here."))

        // GraphQL errors or missing data must fail, not return empty.
        assertFailsWith<IllegalStateException> {
            AniListReviewsSource.parseAniListReviewsResponse("""{"errors":[{"message":"Too many requests"}]}""", 1, false)
        }
        assertFailsWith<IllegalStateException> {
            AniListReviewsSource.parseAniListReviewsResponse("""{"data":null}""", 1, false)
        }
    }

    @Test
    fun languageGuessReturnsNullWhenUnclearAndIntegratesWithTranslation() {
        val enText = "This story and the characters are really great, though some episodes were slow."
        val esText = "Esta historia es muy buena porque los personajes tienen una evolución increíble pero los capítulos finales son cortos."
        val unclearText = "10/10 masterpiece"

        assertEquals("en", guessReviewLanguage(enText))
        assertEquals("es", guessReviewLanguage(esText))
        assertEquals("pt", guessReviewLanguage("Essa história é muito boa mas não gostei muito dos episódios finais porque você espera mais dos personagens."))
        assertEquals("fr", guessReviewLanguage("Cette histoire est très bien avec des personnages vraiment intéressants mais les épisodes sont aussi très courts."))
        assertEquals("de", guessReviewLanguage("Die Geschichte ist wirklich sehr gut und die Charaktere sind auch nicht langweilig, aber manche Folgen sind kurz."))
        assertEquals("it", guessReviewLanguage("Questa storia è molto bella con personaggi davvero interessanti però gli episodi sono anche molto brevi."))
        assertNull(guessReviewLanguage(unclearText))

        val fakeTranslator = object : OnDeviceTranslator {
            override val languages = listOf("en", "es", "de")
            private val settingsMap = mutableMapOf<String, String>()
            override fun languageName(code: String) = code
            override fun appLanguage() = "de"
            override fun loadSetting(key: String) = settingsMap[key]
            override fun saveSetting(key: String, value: String) { settingsMap[key] = value }
            override suspend fun isReady(from: String, to: String) = true
            override suspend fun prepare(from: String, to: String) = Unit
            override suspend fun translate(text: String, from: String, to: String) = "$from->$to:$text"
        }
        val translations = CommentTranslations(fakeTranslator)
        translations.change(CommentTranslationSettings(enabled = true, target = "de", untranslated = setOf("es")))

        // Clearly English review is translated to target language (no Trakt login needed).
        assertEquals(LanguagePair("en", "de"), translations.pairFor(guessReviewLanguage(enText), enText))
        // Unclear review has null language and stays as it is.
        assertNull(translations.pairFor(guessReviewLanguage(unclearText), unclearText))
        // Excluded Spanish review stays as it is.
        assertNull(translations.pairFor(guessReviewLanguage(esText), esText))

        // Spoiler review is not readable (and therefore not translated) until revealed.
        val spoilerReview = TraktCommentReview(
            id = 500L,
            authorDisplayName = "SpoilUser",
            comment = enText,
            containsInlineSpoilers = true,
            language = guessReviewLanguage(enText),
            source = CommentSource.ANILIST,
        )
        assertTrue(spoilerReview.hasSpoilerContent)
        val readableBeforeReveal = !spoilerReview.hasSpoilerContent
        assertFalse(readableBeforeReveal)
    }

    @Test
    fun myAnimeListRealCutDownHtmlParsesIdsDatesVotesSpoilersPreliminaryAndEntities() {
        val realCutDownHtml = """
            <div class="review-element js-review-element" data-reactions='{"icon":["1","2","6"],"num":2289,"count":["2228","26","7","2","7","17","2"]}'>
              <div class="body">
                <div title="5:46 AM" class="update_at">Aug 24, 2008</div>
                <div class="username"><a href="https://myanimelist.net/profile/TheLlama">TheLlama</a></div>
                <div class="tags"><div class="tag recommended btn-label js-btn-label" data-id="1">Recommended</div></div>
                <div class="text">
                  I &lt;3 Cowboy Bebop. They chase criminals to
                  <span class="js-visible" style="margin-left: -4px;">...</span>
                  <span class="js-hidden" style="display: none;"> earn money (yes, Ed&amp;rsquo;s a girl) &#127775;.<br /><br />Second paragraph.</span>
                </div>
                <div class="rating mt20 mb20 js-hidden">Reviewer’s Rating: <span class="num">10</span></div>
                <div class="bottom-navi">
                  <div class="icon-reaction js-icon-reaction" data-id="7406"></div>
                  <div class="open"><a href="https://myanimelist.net/reviews.php?id=7406">Open</a></div>
                </div>
              </div>
            </div>
            <div class="review-element js-review-element" data-reactions='{"icon":["1"],"num":42,"count":["42"]}'>
              <div class="body">
                <div title="2:36 PM" class="update_at">Oct 31, 2018</div>
                <div class="username"><a href="https://myanimelist.net/profile/MapzOr">MapzOr</a></div>
                <div class="tags">
                  <div class="tag not-recommended btn-label js-btn-label" data-id="3">Not Recommended</div>
                  <div class="tag preliminary">Preliminary <span>(13/26 eps)</span></div>
                  <div class="tag spoiler">Spoiler</div>
                </div>
                <div class="text">Short review with spoiler tag.</div>
                <div class="rating mt20 mb20 js-hidden">Reviewer’s Rating: <span class="num">4</span></div>
                <div class="bottom-navi">
                  <div class="icon-reaction js-icon-reaction" data-id="291401"></div>
                  <div class="open"><a href="https://myanimelist.net/reviews.php?id=291401">Open</a></div>
                </div>
              </div>
            </div>
        """.trimIndent()

        val parsed = MyAnimeListReviewsSource.parseMyAnimeListReviewsHtml(realCutDownHtml, seasonLabel = "Cowboy Bebop")
        assertEquals(2, parsed.size)

        val first = parsed[0]
        assertEquals(7406L, first.id)
        assertEquals("TheLlama", first.authorDisplayName)
        assertEquals("2008-08-24", first.createdAt)
        assertEquals(2289, first.likes)
        assertEquals(10, first.rating)
        assertFalse(first.spoiler)
        assertEquals("Cowboy Bebop", first.seasonLabel)
        assertTrue(first.comment.contains("I <3 Cowboy Bebop."))
        assertTrue(first.comment.contains("Ed’s a girl) 🌟."))
        assertFalse(first.comment.contains("..."))

        val second = parsed[1]
        assertEquals(291401L, second.id)
        assertNotEquals(first.id, second.id)
        assertEquals("MapzOr", second.authorDisplayName)
        assertEquals("2018-10-31", second.createdAt)
        assertEquals(42, second.likes)
        assertEquals(4, second.rating)
        assertTrue(second.spoiler)

        // Changed markup returns empty list gracefully.
        assertTrue(MyAnimeListReviewsSource.parseMyAnimeListReviewsHtml("<html><body>Changed</body></html>").isEmpty())
    }

    @Test
    fun malMultiSeasonFailureDoesNotHideWorkingSeason() = runTest {
        val sampleHtml = """
            <div class="review-element js-review-element" data-reactions='{"num":10}'>
              <div title="1:00 PM" class="update_at">Jan 2, 2024</div>
              <div class="username"><a href="/profile/User1">User1</a></div>
              <div class="text">Season 2 was awesome.</div>
              <div class="open"><a href="https://myanimelist.net/reviews.php?id=888">Open</a></div>
            </div>
        """.trimIndent()

        val result = MyAnimeListReviewsSource.fetchReviews(
            pending = listOf(MalPage(100), MalPage(200)),
            seasonLabels = mapOf(100 to "Season 1", 200 to "Season 2"),
            fetcher = { (malId) ->
                if (malId == 100) throw IllegalStateException("Season 1 HTTP 500")
                sampleHtml
            },
        )
        assertEquals(1, result.items.size)
        assertEquals("Season 2", result.items[0].seasonLabel)
        assertEquals(888L, result.items[0].id)
        assertTrue(result.error != null)
    }

    @Test
    fun cursorsStopRequestingExhaustedSourceAndRateLimitCooldownAppliesGlobally() = runTest {
        var now = 1_000_000L
        var traktPagesRequested = mutableListOf<Int>()
        var aniListCalls = 0

        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { _, page, _ ->
                traktPagesRequested += page
                TraktCommentsPage(
                    items = listOf(TraktCommentReview(id = page.toLong(), authorDisplayName = "T$page", comment = "trakt $page")),
                    currentPage = page,
                    pageCount = 1, // Trakt has only 1 page
                    itemCount = 1,
                )
            },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10, myanimelist = 20))) },
            fetchAniList = { _, page ->
                aniListCalls++
                if (page == 2) throw RateLimitedException("429", retryAfterSeconds = 60)
                SourceReviewsPage(
                    items = List(5) { idx ->
                        TraktCommentReview(id = (page * 100 + idx).toLong(), authorDisplayName = "A$idx", comment = "ani", source = CommentSource.ANILIST)
                    },
                    hasNextPage = true,
                    pageCount = 1, // Intentionally stale/wrong lastPage while hasNextPage=true
                    itemCount = 5,
                )
            },
            nowMs = { now },
        )

        val p1 = repo.getCommentsPage(meta("tt2560140", type = "anime"), page = 1)
        assertEquals(6, p1.items.size)
        assertEquals(2, p1.pageCount) // hasNextPage=true keeps paging open even though AniList lastPage was 1
        assertEquals(listOf(1), traktPagesRequested)

        // Page 2: Trakt is already exhausted so it must NOT be asked again; AniList hits 429.
        assertFailsWith<RateLimitedException> {
            repo.getCommentsPage(meta("tt2560140", type = "anime"), page = 2)
        }
        assertEquals(listOf(1), traktPagesRequested)
        assertEquals(2, aniListCalls)

        // During 60s cooldown, even a DIFFERENT title must not hit AniList at all.
        now += 10_000L
        assertFailsWith<RateLimitedException> {
            repo.getCommentsPage(meta("anilist:999", type = "anime"), page = 1)
        }
        assertEquals(2, aniListCalls)
    }

    @Test
    fun partialFailureCacheExpiresAfterOneMinuteAndProfileSwitchIsolatesCache() = runTest {
        var now = 10_000L
        var activeProfile = 1
        var traktCalls = 0
        var aniListCalls = 0

        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { activeProfile },
            fetchTrakt = { _, _, _ ->
                traktCalls++
                throw IllegalStateException("Trakt down")
            },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, _ ->
                aniListCalls++
                SourceReviewsPage(
                    items = List(5) { i ->
                        TraktCommentReview(id = i.toLong(), authorDisplayName = "A$i", comment = "ok", source = CommentSource.ANILIST)
                    },
                    hasNextPage = false,
                    pageCount = 1,
                    itemCount = 5,
                )
            },
            nowMs = { now },
        )

        val testMeta = meta("tt2560140", type = "anime")
        val first = repo.getCommentsPage(testMeta, page = 1, profileId = 1)
        assertEquals(5, first.items.size)
        assertEquals(1, aniListCalls)

        // Within 1 minute: served from cache.
        now += 30_000L
        repo.getCommentsPage(testMeta, page = 1, profileId = 1)
        assertEquals(1, aniListCalls)

        // After 1 minute: partial failure cache expired, so it refreshes.
        now += 35_000L
        repo.getCommentsPage(testMeta, page = 1, profileId = 1)
        assertEquals(2, aniListCalls)

        // Profile switch: profile 2 never gets profile 1's cached page.
        activeProfile = 2
        repo.getCommentsPage(testMeta, page = 1, profileId = 2)
        assertEquals(3, aniListCalls)
        assertEquals(3, traktCalls)
    }

    @Test
    fun nonAnimeBypassesAnimeLayerAndAnimeOnlyIdUsesArmImdbForTrakt() = runTest {
        var armCalls = 0
        var traktImdbSeen: String? = null
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { m, page, _ ->
                traktImdbSeen = m.imdbId
                TraktCommentsPage(
                    items = listOf(TraktCommentReview(id = 1L, authorDisplayName = "TraktUser", comment = "hello")),
                    currentPage = page,
                    pageCount = 1,
                    itemCount = 1,
                )
            },
            resolveAnimeIds = {
                armCalls++
                ResolvedAnimeIds(listOf(ArmEntry(anilist = 16498, myanimelist = 16498, imdb = "tt2560140", media = "TV")))
            },
            fetchAniList = { _, _ -> SourceReviewsPage(emptyList(), hasNextPage = false, pageCount = 0, itemCount = 0) },
            fetchMyAnimeList = { _, _, _ -> MalFetchResult(emptyList()) },
        )

        // Non-anime movie goes directly to Trakt without ARM.
        val moviePage = repo.getCommentsPage(meta("tt0133093", type = "movie", genres = listOf("Sci-Fi")), page = 1)
        assertEquals(1, moviePage.items.size)
        assertEquals(0, armCalls)

        // Kitsu-only anime resolves ARM IMDb id and passes it to Trakt.
        val animePage = repo.getCommentsPage(meta("kitsu:7442", type = "anime"), page = 1)
        assertEquals(1, animePage.items.size)
        assertEquals(1, armCalls)
        assertEquals("tt2560140", traktImdbSeen)
    }

    @Test
    fun cancellationIsPropagatedAndSlowSourceTimesOutWithoutHidingFastSource() = runTest {
        val aniItem = TraktCommentReview(id = 7L, authorDisplayName = "Fast", comment = "Quick", source = CommentSource.ANILIST)
        val slowRepo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { _, _, _ ->
                delay(5_000)
                TraktCommentsPage(emptyList(), 1, 0, 0)
            },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, _ -> SourceReviewsPage(listOf(aniItem), hasNextPage = false, pageCount = 1, itemCount = 1) },
            sourceTimeoutMs = 100L,
        )
        assertEquals(listOf(aniItem), slowRepo.getCommentsPage(meta("tt2560140", type = "anime"), page = 1).items)

        val cancelRepo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, _ -> throw CancellationException("left screen") },
        )
        assertFailsWith<CancellationException> {
            cancelRepo.getCommentsPage(meta("anilist:10", type = "anime"), page = 1)
        }
    }

    @Test
    fun armFastAniListHangsKeepsResolvedIdsForMalAndMappedTrakt() = runTest {
        var traktImdb: String? = null
        val traktItem = TraktCommentReview(id = 10L, authorDisplayName = "TraktUser", comment = "from trakt")
        val malItem = TraktCommentReview(id = 20L, authorDisplayName = "MalUser", comment = "from mal", source = CommentSource.MYANIMELIST)

        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { m, page, _ ->
                traktImdb = m.imdbId
                TraktCommentsPage(listOf(traktItem), page, 1, 1)
            },
            resolveAnimeIds = {
                ResolvedAnimeIds(listOf(ArmEntry(anilist = 16498, myanimelist = 16498, imdb = "tt2560140", media = "TV")))
            },
            fetchAniList = { _, _ ->
                delay(5_000)
                SourceReviewsPage(emptyList())
            },
            fetchMyAnimeList = { pending, _, _ ->
                assertEquals(listOf(MalPage(16498)), pending)
                MalFetchResult(listOf(malItem))
            },
            sourceTimeoutMs = 100L,
        )

        val page = repo.getCommentsPage(meta("kitsu:7442", type = "anime"), page = 1)
        assertEquals("tt2560140", traktImdb)
        assertEquals(listOf(traktItem, malItem), page.items)
    }

    @Test
    fun pagingAfterAniListFailureRetriesFailedPageWithoutSkipping() = runTest {
        val traktRequested = mutableListOf<Int>()
        val aniListRequested = mutableListOf<Int>()
        var aniListFirstAttempt = true

        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { _, page, _ ->
                traktRequested += page
                TraktCommentsPage(
                    items = List(5) { i ->
                        TraktCommentReview(id = (page * 100 + i).toLong(), authorDisplayName = "T$page-$i", comment = "t")
                    },
                    currentPage = page,
                    pageCount = 5,
                    itemCount = 25,
                )
            },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, page ->
                aniListRequested += page
                if (aniListFirstAttempt) {
                    aniListFirstAttempt = false
                    throw IllegalStateException("AniList 500 on page 1")
                }
                SourceReviewsPage(
                    items = listOf(
                        TraktCommentReview(id = page.toLong(), authorDisplayName = "A$page", comment = "a", source = CommentSource.ANILIST),
                    ),
                    hasNextPage = true,
                    pageCount = page + 1,
                    itemCount = 10,
                )
            },
        )

        val m = meta("tt2560140", type = "anime")
        // Combined page 1: Trakt 1 succeeds, AniList 1 fails.
        repo.getCommentsPage(m, page = 1)
        // Combined page 2: Trakt 2 + AniList 1 (retried, NOT skipped to 2!).
        repo.getCommentsPage(m, page = 2)
        // Combined page 3: Trakt 3 + AniList 2.
        repo.getCommentsPage(m, page = 3)

        assertEquals(listOf(1, 2, 3), traktRequested)
        assertEquals(listOf(1, 1, 2), aniListRequested)
    }

    @Test
    fun malRateLimitOnLaterSeasonKeepsFinishedReviewsStartsCooldownAndUsesOneMinuteCache() = runTest {
        var now = 100_000L
        var malCalls = 0
        val s1Html = """
            <div class="review-element js-review-element" data-reactions='{"num":15}'>
              <div title="1:00 PM" class="update_at">Jan 2, 2024</div>
              <div class="username"><a href="/profile/S1User">S1User</a></div>
              <div class="text">Season 1 review text.</div>
              <div class="open"><a href="https://myanimelist.net/reviews.php?id=101">Open</a></div>
            </div>
        """.trimIndent()

        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(myanimelist = 1), ArmEntry(myanimelist = 2))) },
            fetchAniList = { _, _ -> SourceReviewsPage(emptyList(), hasNextPage = false) },
            fetchMyAnimeList = { pending, labels, timeout ->
                malCalls++
                MyAnimeListReviewsSource.fetchReviews(pending, labels, timeout) { (malId) ->
                    if (malId == 1) s1Html else throw RateLimitedException("MAL 429", retryAfterSeconds = 120)
                }
            },
            nowMs = { now },
        )

        val p1 = repo.getCommentsPage(meta("mal:1", type = "anime"), page = 1)
        assertEquals(1, p1.items.size)
        assertEquals(101L, p1.items[0].id)
        assertEquals(1, malCalls)

        // Cooldown is active globally for MAL (120s): another title must not hit MAL.
        now += 30_000L
        assertFailsWith<RateLimitedException> {
            repo.getCommentsPage(meta("mal:999", type = "anime"), page = 1)
        }
        assertEquals(1, malCalls)

        // After 1 minute, partial page 1 cache expires, and cooldown still blocks MAL without a request.
        now += 35_000L
        assertFailsWith<RateLimitedException> {
            repo.getCommentsPage(meta("mal:1", type = "anime"), page = 1)
        }
        assertEquals(1, malCalls)
    }

    @Test
    fun malTimeoutOnThirdSeasonKeepsFirstTwoSeasonsAndMarksIncomplete() = runTest {
        fun sample(id: Long, text: String) = """
            <div class="review-element js-review-element" data-reactions='{"num":10}'>
              <div title="1:00 PM" class="update_at">Jan 2, 2024</div>
              <div class="username"><a href="/profile/U$id">U$id</a></div>
              <div class="text">$text</div>
              <div class="open"><a href="https://myanimelist.net/reviews.php?id=$id">Open</a></div>
            </div>
        """.trimIndent()

        val result = MyAnimeListReviewsSource.fetchReviews(
            pending = listOf(MalPage(1), MalPage(2), MalPage(3)),
            seasonLabels = mapOf(1 to "S1", 2 to "S2", 3 to "S3"),
            timeoutMs = 150L,
            fetcher = { (malId) ->
                when (malId) {
                    1 -> sample(11L, "Season 1 review")
                    2 -> sample(22L, "Season 2 review")
                    else -> {
                        delay(5_000)
                        sample(33L, "Season 3 review")
                    }
                }
            },
        )
        assertEquals(listOf(11L, 22L), result.items.map { it.id }.sorted())
        assertTrue(result.error != null)
    }

    @Test
    fun aniListCleaningHandlesRealMarksAndPreservesLegitimateSymbols() {
        val raw = """
            ##Cowboy Bebop Review
            __Review em Português:__
            ___Shingeki no Kyojin_ (_Attack on Titan___)
            #Genre and Summary

            Bold across
            a **single
            line break** stays clean.

            Keep #1 anime, I am #TeamLevi, snake_case, 5 * 3, and f****d untouched.
        """.trimIndent()

        val cleaned = AniListReviewsSource.cleanAniListReviewBody(raw).text
        assertTrue(cleaned.contains("Cowboy Bebop Review"))
        assertFalse(cleaned.contains("##"))
        assertTrue(cleaned.contains("Review em Português:"))
        assertFalse(cleaned.contains("__"))
        assertTrue(cleaned.contains("Shingeki no Kyojin (Attack on Titan)"))
        assertTrue(cleaned.contains("Genre and Summary"))
        assertFalse(cleaned.contains("#Genre"))
        assertTrue(cleaned.contains("a single\nline break stays clean."))
        assertTrue(cleaned.contains("#1 anime"))
        assertTrue(cleaned.contains("I am #TeamLevi"))
        assertTrue(cleaned.contains("snake_case"))
        assertTrue(cleaned.contains("5 * 3"))
        assertTrue(cleaned.contains("f****d"))
    }

    @Test
    fun twentyThousandCharacterReviewWithUnclosedMarksCleansAndGuessesQuickly() {
        val sentence = "This story and the characters are really great, though some episodes were slow. "
        val repeated = sentence.repeat(260) // > 20,000 chars
        val raw = "~!Unclosed spoiler\n\n__Unclosed bold start $repeated\n\n~~~Unclosed center tail"
        assertTrue(raw.length > 20_000)

        val cleaned = AniListReviewsSource.cleanAniListReviewBody(raw)
        assertTrue(cleaned.text.length > 19_000)
        assertFalse(cleaned.text.contains("__Unclosed"))
        assertTrue(cleaned.text.contains("Unclosed bold start"))
        assertEquals("en", guessReviewLanguage(cleaned.text))
    }
}
