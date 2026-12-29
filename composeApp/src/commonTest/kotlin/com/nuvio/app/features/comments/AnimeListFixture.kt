package com.nuvio.app.features.comments

import kotlinx.coroutines.Dispatchers

/** Entries of the published list of 29 December 2026, shortened to the fields that count. */
internal object AnimeListFixture {
    /** Three seasons that TMDB has as one. */
    const val FRIEREN = """
            {"type":"TV","anidb_id":17617,"anilist_id":154587,"imdb_id":["tt22248376"],"kitsu_id":46474,"mal_id":52991,"themoviedb_id":{"tv":209867},"season":{"tvdb":1,"tmdb":1}},
            {"type":"TV","anidb_id":18886,"anilist_id":182255,"imdb_id":["tt22248376"],"kitsu_id":49240,"mal_id":59978,"themoviedb_id":{"tv":209867},"season":{"tvdb":2,"tmdb":1},"episode_offset":{"tmdb":28}},
            {"type":"TV","anidb_id":19977,"anilist_id":209939,"imdb_id":["tt22248376"],"kitsu_id":50629,"mal_id":63816,"themoviedb_id":{"tv":209867},"season":{"tvdb":3,"tmdb":1},"episode_offset":{"tmdb":38}}
    """

    /** Also a film and an OVA among the series' specials, and an entry without a number at a review service. */
    const val ATTACK_ON_TITAN = """
            {"type":"TV","anidb_id":9541,"anilist_id":16498,"imdb_id":["tt2560140"],"kitsu_id":7442,"mal_id":16498,"themoviedb_id":{"tv":1429},"season":{"tvdb":1,"tmdb":1}},
            {"type":"OVA","anidb_id":9826,"anilist_id":18397,"imdb_id":["tt2560140"],"kitsu_id":7694,"mal_id":18397,"themoviedb_id":{"tv":1429},"season":{"tvdb":0,"tmdb":0}},
            {"type":"MOVIE","anidb_id":10583,"imdb_id":["tt3646944","tt3646946"],"themoviedb_id":{"tv":1429},"season":{"tvdb":0,"tmdb":0}},
            {"type":"TV","anidb_id":10944,"anilist_id":20958,"imdb_id":["tt2560140"],"kitsu_id":8671,"mal_id":25777,"themoviedb_id":{"tv":1429},"season":{"tvdb":2,"tmdb":2}},
            {"type":"TV","anidb_id":13241,"anilist_id":99147,"imdb_id":["tt2560140"],"kitsu_id":13569,"mal_id":35760,"themoviedb_id":{"tv":1429},"season":{"tvdb":3,"tmdb":3}},
            {"type":"MOVIE","anidb_id":13546,"anilist_id":100465,"imdb_id":["tt7941892"],"kitsu_id":41487,"mal_id":36702,"themoviedb_id":{"tv":1429},"season":{"tvdb":0,"tmdb":0}},
            {"type":"TV","anidb_id":14444,"anilist_id":104578,"imdb_id":["tt2560140"],"kitsu_id":41982,"mal_id":38524,"themoviedb_id":{"tv":1429},"season":{"tvdb":3,"tmdb":3},"episode_offset":{"tvdb":12,"tmdb":12}},
            {"type":"TV","anidb_id":14977,"anilist_id":110277,"imdb_id":["tt2560140"],"kitsu_id":42422,"mal_id":40028,"themoviedb_id":{"tv":1429},"season":{"tvdb":4,"tmdb":4}},
            {"type":"TV","anidb_id":16177,"anilist_id":131681,"imdb_id":["tt2560140"],"kitsu_id":44240,"mal_id":48583,"themoviedb_id":{"tv":1429},"season":{"tvdb":4,"tmdb":4},"episode_offset":{"tvdb":16,"tmdb":16}},
            {"type":"SPECIAL","anidb_id":17303,"anilist_id":146984,"imdb_id":["tt2560140"],"kitsu_id":46038,"mal_id":51535,"themoviedb_id":{"tv":1429},"season":{"tvdb":4,"tmdb":4},"episode_offset":{"tvdb":28,"tmdb":28}}
    """

    /**
     * Cowboy Bebop, Outlaw Star, one without an IMDb or TMDB number, the series and the film that are both TMDB's 61695,
     * A Silent Voice, and a film with two IMDb and two TMDB numbers.
     */
    const val OTHERS = """
            {"type":"TV","anidb_id":23,"anilist_id":1,"imdb_id":["tt0213338"],"kitsu_id":1,"mal_id":1,"themoviedb_id":{"tv":30991},"season":{"tvdb":1,"tmdb":1}},
            {"type":"TV","anidb_id":54,"anilist_id":403,"kitsu_id":370,"mal_id":403,"season":{"tvdb":1}},
            {"type":"TV","anidb_id":171,"anilist_id":400,"imdb_id":["tt0266171"],"kitsu_id":7726,"mal_id":400,"themoviedb_id":{"tv":35106},"season":{"tvdb":1,"tmdb":1}},
            {"type":"SPECIAL","anidb_id":8087,"anilist_id":9940,"imdb_id":["tt1837602"],"kitsu_id":5952,"mal_id":9940,"themoviedb_id":{"movie":[61695]}},
            {"type":"TV","anidb_id":9518,"anilist_id":18153,"imdb_id":["tt3114376"],"kitsu_id":7714,"mal_id":18153,"themoviedb_id":{"tv":61695},"season":{"tvdb":1,"tmdb":1}},
            {"type":"MOVIE","anidb_id":10937,"anilist_id":20954,"imdb_id":["tt5323662"],"kitsu_id":10028,"mal_id":28851,"themoviedb_id":{"movie":[378064]}},
            {"type":"MOVIE","anidb_id":17273,"anilist_id":146609,"imdb_id":["tt28813303","tt28813376"],"kitsu_id":45989,"mal_id":51358,"themoviedb_id":{"movie":[1172228,1172229]}}
    """

    const val ALL = "[$FRIEREN,$ATTACK_ON_TITAN,$OTHERS]"
}

/** The device and the network of a test. Files stay when a new store is made: that is the app's next start. */
internal class FakeAnimeListPlatform(var published: String = AnimeListFixture.ALL) : AnimeListPlatform {
    val files = mutableMapOf<String, ByteArray>()
    /** The If-None-Match of every download. */
    val asked = mutableListOf<String?>()
    var etag = "\"1\""
    /** Runs before the answer: it can wait or fail. */
    var beforeAnswer: suspend () -> Unit = {}
    var status = 200
    var canWrite = true

    override fun read(name: String): ByteArray? = files[name]

    override fun write(name: String, bytes: ByteArray) {
        if (!canWrite) throw IllegalStateException("disk full")
        files[name] = bytes
    }

    override suspend fun download(url: String, etag: String?, onBytes: (ByteArray, Int) -> Unit): AnimeListAnswer {
        asked += etag
        beforeAnswer()
        if (status != 200) return AnimeListAnswer(status, null)
        if (etag == this.etag) return AnimeListAnswer(304, etag)
        // Small parts in one buffer that is used again, as a real download gives them.
        val body = published.encodeToByteArray()
        val buffer = ByteArray(7)
        for (start in body.indices step buffer.size) {
            val length = minOf(buffer.size, body.size - start)
            body.copyInto(buffer, 0, start, start + length)
            onBytes(buffer, length)
        }
        return AnimeListAnswer(200, this.etag)
    }

    fun store(nowMs: () -> Long = { 0L }, minEntries: Int = 1) = AnimeListStore(
        platform = { this },
        nowMs = nowMs,
        worker = Dispatchers.Unconfined,
        minEntries = minEntries,
        minLinked = 0,
    )
}

internal fun animeListOf(published: String): AnimeList = AnimeListParser().run {
    val bytes = published.encodeToByteArray()
    feed(bytes, bytes.size)
    finish(minEntries = 0, minLinked = 0)
}
