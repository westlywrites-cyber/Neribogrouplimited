package com.westly.neribogroup.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Everything of Outreach Mail, Brand Ambassadors and Promo Studio. Newest first for emails and videos. */
data class PromoData(
    val ambassadors: List<Ambassador> = emptyList(),
    val outreach: List<OutreachEmail> = emptyList(),
    val videos: List<PromoVideo> = emptyList()
)

/** Who the video is with: a signed ambassador, or the company's own social accounts. */
enum class PromoSource { AMBASSADOR, OWN }

/** PLANNED, then SHOT (filmed), then LIVE (the 30-day adverts were started). */
enum class PromoStatus { PLANNED, SHOT, LIVE }

data class PromoScene(
    val seconds: Int,
    val visual: String,
    val voiceOver: String,
    val onScreen: String
)

/** [byClaude] is false for the instant script the app writes and true when Claude's script replaced it. */
data class PromoScript(
    val scenes: List<PromoScene>,
    val callToAction: String,
    val caption: String,
    val byClaude: Boolean
)

data class PromoVideo(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val brief: String,
    /** How long the video itself is: 15, 30 or 60 seconds. */
    val lengthSeconds: Int,
    val source: PromoSource,
    val ambassadorId: String = "",
    /** The ambassador's name, or the company name. Refreshed when the video goes live. */
    val sourceName: String,
    /** The followers per platform. Refreshed when the video goes live. */
    val platforms: List<AdvertPlatform>,
    /** Empty = every app that can run adverts. */
    val appIds: List<String> = emptyList(),
    /** Empty = every channel of those apps. */
    val channels: List<Channel> = emptyList(),
    /** The day the 30 days start, "yyyy-MM-dd". */
    val startDayKey: String,
    val createdMillis: Long,
    val status: PromoStatus = PromoStatus.PLANNED,
    val script: PromoScript? = null,
    /** True while Claude's script is still expected. */
    val scriptWaiting: Boolean = false,
    /** How many of Claude's scripts were refused (0 to 3). The next job key depends on it. */
    val scriptAttempts: Int = 0,
    val liveMillis: Long = 0L,
    /** How many adverts were started when it went live. */
    val advertCount: Int = 0
) {
    val totalFollowers: Long get() = platforms.sumOf { it.followers }
}

object PromoEngine {

    /** Every promo video runs 30 days. */
    const val DAYS = 30
    const val MAX_VIDEOS = 100
    const val MAX_ATTEMPTS = 3
    val LENGTHS: List<Int> = listOf(15, 30, 60)

    private val lineBreaks = Regex("[\\r\\n]+")

    // ---------------------------------------------------------------------------------------------
    // Where the followers come from
    // ---------------------------------------------------------------------------------------------

    /** The platform names an advert may use: the six fixed ones, then the Socials accounts the owner added. */
    fun allowedNames(ledger: Ledger): List<String> =
        AdvertEngine.allowedPlatformNames(SocialsRules.extraAdvertNames(ledger.socials))

    /** The company's own followers right now, one entry per platform that has followers. */
    fun ownPlatforms(ledger: Ledger): List<AdvertPlatform> {
        val allowed = allowedNames(ledger)
        // An account named "instagram" counts as the fixed "Instagram": names are matched ignoring case.
        val mapped = ledger.socials.accounts.filter { it.followers > 0L }.mapNotNull { acc ->
            val n = allowed.firstOrNull { it.trim().equals(acc.name.trim(), ignoreCase = true) }
            if (n == null) null else AdvertPlatform(n, acc.followers)
        }
        return AmbassadorRules.cleanPlatforms(mapped, allowed)
    }

    /**
     * The quick-fill choices of the New advert form: every ambassador (a Celebrity advert) and the company's own
     * accounts with their followers right now (a Blog advert). Only choices that have followers are listed.
     */
    fun advertPresets(ledger: Ledger): List<AdvertPreset> {
        val names = allowedNames(ledger)
        val out = ArrayList<AdvertPreset>()
        for (a in ledger.promo.ambassadors) {
            val platforms = AmbassadorRules.cleanPlatforms(a.platforms, names)
            if (platforms.isNotEmpty()) out.add(AdvertPreset(a.name, a.name, AdvertType.CELEBRITY, platforms))
        }
        val own = ownPlatforms(ledger)
        if (own.isNotEmpty()) {
            out.add(AdvertPreset("Our own accounts", sourceName(ledger, PromoSource.OWN, ""), AdvertType.BLOG, own))
        }
        return out
    }

    fun ambassadorOf(ledger: Ledger, id: String): Ambassador? = ledger.promo.ambassadors.firstOrNull { it.id == id }

    fun sourcePlatforms(ledger: Ledger, source: PromoSource, ambassadorId: String): List<AdvertPlatform> =
        if (source == PromoSource.OWN) ownPlatforms(ledger)
        else ambassadorOf(ledger, ambassadorId)?.let { AmbassadorRules.cleanPlatforms(it.platforms, allowedNames(ledger)) }
            ?: emptyList()

    fun sourceName(ledger: Ledger, source: PromoSource, ambassadorId: String): String =
        if (source == PromoSource.OWN) ledger.company.name.trim().ifEmpty { "Neribo Group" }
        else ambassadorOf(ledger, ambassadorId)?.name ?: ""

    // ---------------------------------------------------------------------------------------------
    // Which adverts a video makes
    // ---------------------------------------------------------------------------------------------

    /** The apps a video may advertise: apps on Google Play, the Apple Store or a website (never the built-in ones). */
    fun eligibleApps(ledger: Ledger): List<AppData> =
        ledger.apps.filter { it.googlePlayEnabled && it.id != SOFTWARE_APP_ID && it.id != HOSTING_APP_ID }

    /** One advert per app and channel. Empty [appIds] / [channels] mean all of them. */
    fun targets(ledger: Ledger, appIds: List<String>, channels: List<Channel>): List<Pair<AppData, Channel>> {
        val out = ArrayList<Pair<AppData, Channel>>()
        for (app in eligibleApps(ledger)) {
            if (appIds.isNotEmpty() && app.id !in appIds) continue
            for (ch in ChannelRules.enabled(app)) {
                if (channels.isNotEmpty() && ch !in channels) continue
                out.add(Pair(app, ch))
            }
        }
        return out
    }

    /**
     * Shares each platform's followers evenly over [n] adverts. The left-over followers go one each to the first
     * adverts, so nothing is lost: the shares of a platform always add up to its followers.
     */
    fun split(platforms: List<AdvertPlatform>, n: Int): List<List<AdvertPlatform>> {
        if (n <= 0) return emptyList()
        val out = ArrayList<List<AdvertPlatform>>()
        for (i in 0 until n) {
            val mine = ArrayList<AdvertPlatform>()
            for (p in platforms) {
                val base = p.followers / n
                val extra = if (i < (p.followers % n).toInt()) 1L else 0L
                val share = base + extra
                if (share > 0L) mine.add(AdvertPlatform(p.name, share))
            }
            out.add(mine)
        }
        return out
    }

    class Plan(
        val targets: List<Pair<AppData, Channel>>,
        val shares: List<List<AdvertPlatform>>,
        val platforms: List<AdvertPlatform>,
        val name: String,
        /** Null when the adverts can be made. */
        val error: String?
    ) {
        val totalFollowers: Long get() = platforms.sumOf { it.followers }
    }

    /** Works out the adverts of a video from the followers as they are now, and checks every one of them. */
    fun plan(
        ledger: Ledger,
        source: PromoSource,
        ambassadorId: String,
        appIds: List<String>,
        channels: List<Channel>,
        startInDays: Int
    ): Plan {
        val name = sourceName(ledger, source, ambassadorId)
        val platforms = sourcePlatforms(ledger, source, ambassadorId)
        val targets = targets(ledger, appIds, channels)
        fun fail(text: String) = Plan(targets, emptyList(), platforms, name, text)
        if (source == PromoSource.AMBASSADOR && name.isEmpty()) return fail("Choose an ambassador.")
        if (platforms.isEmpty()) {
            return fail(
                if (source == PromoSource.OWN) "Your own accounts have no followers yet."
                else "This ambassador has no followers yet."
            )
        }
        if (targets.isEmpty()) return fail("No app on these channels can run adverts.")
        val shares = split(platforms, targets.size)
        val extra = SocialsRules.extraAdvertNames(ledger.socials)
        for ((i, t) in targets.withIndex()) {
            val problem = AdvertEngine.advertError(t.first, name, shares[i], startInDays, DAYS, extra)
            if (problem != null) {
                return if (targets.size > 1) {
                    Plan(
                        targets, shares, platforms, name,
                        "Not enough followers to share over " + targets.size +
                            " adverts: each advert needs at least " + AdvertEngine.MIN_TOTAL_FOLLOWERS + " followers."
                    )
                } else {
                    Plan(targets, shares, platforms, name, problem)
                }
            }
        }
        return Plan(targets, shares, platforms, name, null)
    }

    private fun todayKey(now: Long): String = dayKey(now)

    private fun startKey(now: Long, startInDays: Int): String =
        Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().plusDays(startInDays.toLong()).toString()

    /** Days from today to the start day, never below 0 and never above 30. */
    fun startInDaysFor(startDayKey: String, now: Long): Int {
        val n = runCatching {
            ChronoUnit.DAYS.between(LocalDate.parse(todayKey(now)), LocalDate.parse(startDayKey))
        }.getOrDefault(0L)
        return n.toInt().coerceIn(0, AdvertEngine.MAX_START_IN_DAYS)
    }

    // ---------------------------------------------------------------------------------------------
    // Making and changing videos
    // ---------------------------------------------------------------------------------------------

    /** Null when the video is allowed, otherwise one plain sentence. */
    fun videoError(
        ledger: Ledger,
        title: String,
        brief: String,
        lengthSeconds: Int,
        source: PromoSource,
        ambassadorId: String,
        appIds: List<String>,
        channels: List<Channel>,
        startInDays: Int
    ): String? {
        val t = title.trim()
        if (t.length < 3) return "Type a title (at least 3 letters)."
        if (t.length > 80) return "The title can have at most 80 letters."
        if (brief.trim().length > 400) return "The brief can have at most 400 letters."
        if (lengthSeconds !in LENGTHS) return "Choose 15, 30 or 60 seconds."
        if (startInDays < 0 || startInDays > AdvertEngine.MAX_START_IN_DAYS) return "The video must start within the next 30 days."
        if (ledger.promo.videos.size >= MAX_VIDEOS) return "You can keep at most $MAX_VIDEOS videos. Delete an old one first."
        return plan(ledger, source, ambassadorId, appIds, channels, startInDays).error
    }

    /** Saves a new video with the app's instant script. Returns [ledger] unchanged when it is not allowed. */
    fun addVideo(
        ledger: Ledger,
        title: String,
        brief: String,
        lengthSeconds: Int,
        source: PromoSource,
        ambassadorId: String,
        appIds: List<String>,
        channels: List<Channel>,
        startInDays: Int,
        now: Long
    ): Ledger {
        if (videoError(ledger, title, brief, lengthSeconds, source, ambassadorId, appIds, channels, startInDays) != null) {
            return ledger
        }
        val plan = plan(ledger, source, ambassadorId, appIds, channels, startInDays)
        val draft = PromoVideo(
            title = title.trim(),
            brief = brief.trim().replace(lineBreaks, " "),
            lengthSeconds = lengthSeconds,
            source = source,
            ambassadorId = if (source == PromoSource.AMBASSADOR) ambassadorId else "",
            sourceName = plan.name,
            platforms = plan.platforms,
            appIds = appIds,
            channels = channels,
            startDayKey = startKey(now, startInDays),
            createdMillis = now
        )
        val video = draft.copy(
            script = PromoScriptWriter.instant(draft, plan.targets.map { it.first.name }.distinct()),
            scriptWaiting = true
        )
        val list = listOf(video) + ledger.promo.videos
        return ledger.copy(promo = ledger.promo.copy(videos = list))
    }

    fun markShot(data: PromoData, id: String): PromoData = data.copy(
        videos = data.videos.map { if (it.id == id && it.status == PromoStatus.PLANNED) it.copy(status = PromoStatus.SHOT) else it }
    )

    fun deleteVideo(data: PromoData, id: String): PromoData = data.copy(videos = data.videos.filter { it.id != id })

    class GoLive(val ledger: Ledger, val error: String?)

    /**
     * Starts the 30-day adverts of a video: one advert per app and channel, each with its share of the followers
     * as they are right now. An ambassador's advert is a Celebrity advert; the company's own accounts count as a Blog
     * (a third of the followers). Everything is checked first, so it is all made or nothing is.
     */
    fun goLive(ledger: Ledger, id: String, now: Long): GoLive {
        val video = ledger.promo.videos.firstOrNull { it.id == id } ?: return GoLive(ledger, "This video is not there any more.")
        if (video.status == PromoStatus.LIVE) return GoLive(ledger, "This video is already live.")
        val startIn = startInDaysFor(video.startDayKey, now)
        val plan = plan(ledger, video.source, video.ambassadorId, video.appIds, video.channels, startIn)
        if (plan.error != null) return GoLive(ledger, plan.error)
        val type = if (video.source == PromoSource.OWN) AdvertType.BLOG else AdvertType.CELEBRITY
        val extra = SocialsRules.extraAdvertNames(ledger.socials)
        val byId = LinkedHashMap<String, AppData>()
        for (a in ledger.apps) byId[a.id] = a
        for ((i, t) in plan.targets.withIndex()) {
            val current = byId[t.first.id] ?: return GoLive(ledger, "An app is not there any more.")
            val updated = AdvertEngine.create(current, plan.name, type, t.second, plan.shares[i], startIn, DAYS, now, extra)
            if (updated === current) return GoLive(ledger, "An advert could not be made for " + current.name + ".")
            byId[t.first.id] = updated
        }
        val apps = ledger.apps.map { byId[it.id] ?: it }
        val live = video.copy(
            status = PromoStatus.LIVE,
            liveMillis = now,
            sourceName = plan.name,
            platforms = plan.platforms,
            advertCount = plan.targets.size
        )
        val videos = ledger.promo.videos.map { if (it.id == id) live else it }
        return GoLive(ledger.copy(apps = apps, promo = ledger.promo.copy(videos = videos)), null)
    }

    // ---------------------------------------------------------------------------------------------
    // Claude's script
    // ---------------------------------------------------------------------------------------------

    /** Puts Claude's script in. Nothing changes when no script is expected any more. */
    fun withScript(data: PromoData, id: String, script: PromoScript): PromoData = data.copy(
        videos = data.videos.map {
            if (it.id == id && it.scriptWaiting) it.copy(script = script, scriptWaiting = false) else it
        }
    )

    /** A script was refused (or its job is gone): the next job gets a new key, or the app's script stays. */
    fun withScriptAttemptUsed(data: PromoData, id: String): PromoData = data.copy(
        videos = data.videos.map {
            if (it.id != id || !it.scriptWaiting) {
                it
            } else {
                val used = it.scriptAttempts + 1
                if (used >= MAX_ATTEMPTS) it.copy(scriptAttempts = used, scriptWaiting = false) else it.copy(scriptAttempts = used)
            }
        }
    )

    /** Asks Claude again for a video whose script is the app's. */
    fun retryScript(data: PromoData, id: String): PromoData = data.copy(
        videos = data.videos.map {
            if (it.id == id && !it.scriptWaiting && it.script?.byClaude != true) it.copy(scriptWaiting = true, scriptAttempts = 0) else it
        }
    )
}

/** The instant script the app writes the moment a video is saved. Claude's script replaces it at a later roll. */
object PromoScriptWriter {

    private class Beat(val weight: Int, val visual: String, val voiceOver: String, val onScreen: String)

    private fun whatText(appNames: List<String>): String = when (appNames.size) {
        0 -> "Neribo Group"
        1 -> appNames[0]
        2 -> appNames[0] + " and " + appNames[1]
        else -> appNames[0] + ", " + appNames[1] + " and " + (appNames.size - 2) + " more"
    }

    fun instant(video: PromoVideo, appNames: List<String>): PromoScript {
        val own = video.source == PromoSource.OWN
        val who = video.sourceName
        val presenter = if (own) "a member of the team" else who
        val what = whatText(appNames)
        val followers = AdvertEngine.compactFollowers(video.totalFollowers)
        val brief = video.brief.trim().take(140)

        val hook = Beat(
            2,
            "$presenter looks straight into the camera and holds up a phone against a bright, simple background.",
            "Stop scrolling. This one is worth your time.",
            "Watch this"
        )
        val problem = Beat(
            2,
            "Quick cuts of everyday moments where $what would help.",
            "We all know the struggle. There is an easier way.",
            "There is a better way"
        )
        val product = Beat(
            3,
            "A screen recording of $what in use, with $presenter smiling beside the phone.",
            if (brief.isEmpty()) "Meet $what." else "Meet $what. $brief",
            what
        )
        val features = Beat(
            2,
            "Three fast close-ups of the best parts of $what.",
            "Simple to start, quick to use, built for you.",
            "Simple. Quick. Yours."
        )
        val proof = Beat(
            2,
            if (own) "A counter rolls up to $followers followers across our social pages."
            else "A counter rolls up to $followers followers while $who points at the screen.",
            if (own) "Join our growing community of $followers followers."
            else "I am sharing it with my $followers followers because I believe in it.",
            "$followers and counting"
        )
        val howTo = Beat(
            2,
            "$presenter taps the download button and a link banner slides in from the bottom.",
            "Getting started takes less than a minute.",
            "Start in under a minute"
        )
        val cta = Beat(
            2,
            "An end card shows the name $what with the call to action.",
            "Try $what today.",
            "Try it today"
        )

        val beats = when {
            video.lengthSeconds <= 15 -> listOf(hook, product, cta)
            video.lengthSeconds <= 30 -> listOf(hook, problem, product, proof, cta)
            else -> listOf(hook, problem, product, features, proof, howTo, cta)
        }
        val totalWeight = beats.sumOf { it.weight }
        val seconds = IntArray(beats.size) { i ->
            maxOf(1, Math.round(video.lengthSeconds.toDouble() * beats[i].weight / totalWeight).toInt())
        }
        // The last scene takes whatever is left so the scenes always add up to the video length.
        val before = seconds.take(seconds.size - 1).sum()
        seconds[seconds.size - 1] = maxOf(1, video.lengthSeconds - before)

        val scenes = beats.mapIndexed { i, b -> PromoScene(seconds[i], b.visual, b.voiceOver, b.onScreen) }
        return PromoScript(
            scenes = scenes,
            callToAction = "Try $what today.".take(100),
            caption = (video.title + " - " + what + ". #Neribo").take(220),
            byClaude = false
        )
    }
}
