package com.westly.neribogroup.data

import java.util.UUID

/**
 * A celebrity the company has signed as a brand ambassador. Everything here is fictional.
 * The platforms use the same names as adverts (Instagram, TikTok, X, YouTube, Facebook, Other, and the
 * names of Socials accounts the owner added), and only platforms with followers are kept.
 */
data class Ambassador(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val platforms: List<AdvertPlatform>,
    val note: String = "",
    val createdMillis: Long
) {
    /** The followers of all platforms together. Always worked out, never typed. */
    val totalFollowers: Long get() = platforms.sumOf { it.followers }
}

/** One ready-made choice in the New advert form: who it is, whether it counts as a celebrity or a blog, and the followers. */
data class AdvertPreset(
    val label: String,
    val name: String,
    val type: AdvertType,
    val platforms: List<AdvertPlatform>
) {
    val totalFollowers: Long get() = platforms.sumOf { it.followers }
}

object AmbassadorRules {

    const val MAX_AMBASSADORS = 50
    const val MAX_NOTE = 200

    /** Null when the ambassador is allowed, otherwise one plain sentence. [editingId] is the id being edited. */
    fun error(
        data: PromoData,
        editingId: String?,
        name: String,
        platforms: List<AdvertPlatform>,
        allowedNames: List<String>
    ): String? {
        val clean = name.trim()
        if (clean.length < 2) return "Type the name (at least 2 letters)."
        if (clean.length > 60) return "The name can have at most 60 letters."
        val taken = data.ambassadors.any { it.id != editingId && it.name.trim().equals(clean, ignoreCase = true) }
        if (taken) return "There is already an ambassador with this name."
        if (editingId == null && data.ambassadors.size >= MAX_AMBASSADORS) {
            return "You can keep at most $MAX_AMBASSADORS ambassadors."
        }
        val usable = platforms.filter { it.name in allowedNames }
        for (p in usable) {
            if (p.followers < 0L || p.followers > AdvertEngine.MAX_FOLLOWERS_PER_PLATFORM) {
                return "Each platform can have 0 to 2,000,000,000 followers."
            }
        }
        if (usable.none { it.followers > 0L }) return "Type the followers of at least one platform."
        val total = usable.sumOf { maxOf(0L, it.followers) }
        if (total < AdvertEngine.MIN_TOTAL_FOLLOWERS) return "At least 100 followers in total are needed."
        if (total > AdvertEngine.MAX_TOTAL_FOLLOWERS) return "The total followers can be at most 2,000,000,000."
        return null
    }

    /** Keeps the fixed names in their fixed order, then the added Socials names; only platforms with followers. */
    fun cleanPlatforms(platforms: List<AdvertPlatform>, allowedNames: List<String>): List<AdvertPlatform> =
        allowedNames.mapNotNull { n ->
            val followers = platforms.filter { it.name == n }.sumOf { maxOf(0L, it.followers) }
            if (followers > 0L) AdvertPlatform(n, followers) else null
        }

    /** Adds a new ambassador, or replaces the one with [editingId]. Returns [data] unchanged when not allowed. */
    fun save(
        data: PromoData,
        editingId: String?,
        name: String,
        platforms: List<AdvertPlatform>,
        note: String,
        allowedNames: List<String>,
        now: Long
    ): PromoData {
        if (error(data, editingId, name, platforms, allowedNames) != null) return data
        val clean = cleanPlatforms(platforms, allowedNames)
        val cleanNote = note.trim().take(MAX_NOTE)
        if (editingId == null) {
            val made = Ambassador(name = name.trim(), platforms = clean, note = cleanNote, createdMillis = now)
            return data.copy(ambassadors = data.ambassadors + made)
        }
        return data.copy(
            ambassadors = data.ambassadors.map {
                if (it.id == editingId) it.copy(name = name.trim(), platforms = clean, note = cleanNote) else it
            }
        )
    }

    fun delete(data: PromoData, id: String): PromoData =
        data.copy(ambassadors = data.ambassadors.filter { it.id != id })

    /** How many promo videos use this ambassador. */
    fun videosUsing(data: PromoData, id: String): Int =
        data.videos.count { it.source == PromoSource.AMBASSADOR && it.ambassadorId == id }
}
