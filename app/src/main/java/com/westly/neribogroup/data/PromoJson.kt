package com.westly.neribogroup.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Saves and loads [PromoData] inside the ledger file (key "promo"). Reading is tolerant: an entry that cannot be
 * read is skipped, and a ledger without "promo" simply has none.
 */
object PromoJson {

    fun toJson(data: PromoData): JSONObject {
        val root = JSONObject()
        val ambassadors = JSONArray()
        for (a in data.ambassadors) ambassadors.put(ambassadorToJson(a))
        root.put("ambassadors", ambassadors)
        val outreach = JSONArray()
        for (m in data.outreach) outreach.put(mailToJson(m))
        root.put("outreach", outreach)
        val videos = JSONArray()
        for (v in data.videos) videos.put(videoToJson(v))
        root.put("videos", videos)
        return root
    }

    fun fromJson(root: JSONObject?): PromoData {
        if (root == null) return PromoData()
        val ambassadors = ArrayList<Ambassador>()
        val seenA = HashSet<String>()
        val aa = root.optJSONArray("ambassadors") ?: JSONArray()
        for (i in 0 until aa.length()) {
            val a = aa.optJSONObject(i)?.let { ambassadorFromJson(it) } ?: continue
            if (seenA.add(a.id)) ambassadors.add(a)
        }
        val outreach = ArrayList<OutreachEmail>()
        val seenM = HashSet<String>()
        val mm = root.optJSONArray("outreach") ?: JSONArray()
        for (i in 0 until mm.length()) {
            val m = mm.optJSONObject(i)?.let { mailFromJson(it) } ?: continue
            if (seenM.add(m.id)) outreach.add(m)
        }
        val videos = ArrayList<PromoVideo>()
        val seenV = HashSet<String>()
        val vv = root.optJSONArray("videos") ?: JSONArray()
        for (i in 0 until vv.length()) {
            val v = vv.optJSONObject(i)?.let { videoFromJson(it) } ?: continue
            if (seenV.add(v.id)) videos.add(v)
        }
        return PromoData(ambassadors, outreach, videos)
    }

    // ---- platforms ----

    private fun platformsToJson(list: List<AdvertPlatform>): JSONArray {
        val a = JSONArray()
        for (p in list) a.put(JSONObject().put("name", p.name).put("followers", p.followers))
        return a
    }

    private fun platformsFromJson(a: JSONArray?): List<AdvertPlatform> {
        val out = ArrayList<AdvertPlatform>()
        if (a == null) return out
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val name = o.optString("name", "")
            val followers = o.optLong("followers")
            if (name.isNotEmpty() && followers > 0L) out.add(AdvertPlatform(name, followers))
        }
        return out
    }

    // ---- ambassadors ----

    private fun ambassadorToJson(a: Ambassador): JSONObject = JSONObject()
        .put("id", a.id)
        .put("name", a.name)
        .put("platforms", platformsToJson(a.platforms))
        .put("note", a.note)
        .put("created", a.createdMillis)

    private fun ambassadorFromJson(o: JSONObject): Ambassador? {
        val id = o.optString("id", "")
        val name = o.optString("name", "")
        if (id.isEmpty() || name.isEmpty()) return null
        return Ambassador(
            id = id,
            name = name,
            platforms = platformsFromJson(o.optJSONArray("platforms")),
            note = o.optString("note", ""),
            createdMillis = o.optLong("created")
        )
    }

    // ---- outreach ----

    private fun mailToJson(m: OutreachEmail): JSONObject = JSONObject()
        .put("id", m.id)
        .put("toName", m.toName)
        .put("toEmail", m.toEmail)
        .put("subject", m.subject)
        .put("body", m.body)
        .put("created", m.createdMillis)
        .put("status", m.status.name)
        .put("replyName", m.replyName)
        .put("replyBody", m.replyBody)
        .put("replied", m.repliedMillis)
        .put("attempts", m.attempts)
        .put("followUps", followUpsToJson(m.followUps))

    private fun followUpsToJson(list: List<OutreachFollowUp>): JSONArray {
        val array = JSONArray()
        for (f in list) {
            array.put(
                JSONObject()
                    .put("id", f.id)
                    .put("body", f.body)
                    .put("created", f.createdMillis)
                    .put("status", f.status.name)
                    .put("replyName", f.replyName)
                    .put("replyBody", f.replyBody)
                    .put("replied", f.repliedMillis)
                    .put("attempts", f.attempts)
            )
        }
        return array
    }

    private fun followUpsFromJson(array: JSONArray?): List<OutreachFollowUp> {
        if (array == null) return emptyList()
        val out = ArrayList<OutreachFollowUp>()
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            val body = o.optString("body", "")
            if (id.isEmpty() || body.isEmpty() || !seen.add(id)) continue
            val status = runCatching { OutreachStatus.valueOf(o.optString("status", "WAITING")) }
                .getOrDefault(OutreachStatus.WAITING)
            out.add(
                OutreachFollowUp(
                    id = id,
                    body = body,
                    createdMillis = o.optLong("created"),
                    status = status,
                    replyName = o.optString("replyName", ""),
                    replyBody = o.optString("replyBody", ""),
                    repliedMillis = o.optLong("replied"),
                    attempts = o.optInt("attempts", 0).coerceIn(0, OutreachRules.MAX_ATTEMPTS)
                )
            )
        }
        return out
    }

    private fun mailFromJson(o: JSONObject): OutreachEmail? {
        val id = o.optString("id", "")
        val email = o.optString("toEmail", "")
        if (id.isEmpty() || email.isEmpty()) return null
        val status = runCatching { OutreachStatus.valueOf(o.optString("status", "WAITING")) }
            .getOrDefault(OutreachStatus.WAITING)
        return OutreachEmail(
            id = id,
            toName = o.optString("toName", ""),
            toEmail = email,
            subject = o.optString("subject", ""),
            body = o.optString("body", ""),
            createdMillis = o.optLong("created"),
            status = status,
            replyName = o.optString("replyName", ""),
            replyBody = o.optString("replyBody", ""),
            repliedMillis = o.optLong("replied"),
            attempts = o.optInt("attempts", 0).coerceIn(0, OutreachRules.MAX_ATTEMPTS),
            followUps = followUpsFromJson(o.optJSONArray("followUps"))
        )
    }

    // ---- videos ----

    private fun scriptToJson(s: PromoScript): JSONObject {
        val scenes = JSONArray()
        for (sc in s.scenes) {
            scenes.put(
                JSONObject()
                    .put("seconds", sc.seconds)
                    .put("visual", sc.visual)
                    .put("voiceOver", sc.voiceOver)
                    .put("onScreen", sc.onScreen)
            )
        }
        return JSONObject()
            .put("scenes", scenes)
            .put("cta", s.callToAction)
            .put("caption", s.caption)
            .put("byClaude", s.byClaude)
    }

    private fun scriptFromJson(o: JSONObject?): PromoScript? {
        if (o == null) return null
        val a = o.optJSONArray("scenes") ?: return null
        val scenes = ArrayList<PromoScene>()
        for (i in 0 until a.length()) {
            val j = a.optJSONObject(i) ?: continue
            scenes.add(
                PromoScene(
                    seconds = j.optInt("seconds", 1).coerceAtLeast(1),
                    visual = j.optString("visual", ""),
                    voiceOver = j.optString("voiceOver", ""),
                    onScreen = j.optString("onScreen", "")
                )
            )
        }
        if (scenes.isEmpty()) return null
        return PromoScript(
            scenes = scenes,
            callToAction = o.optString("cta", ""),
            caption = o.optString("caption", ""),
            byClaude = o.optBoolean("byClaude", false)
        )
    }

    private fun videoToJson(v: PromoVideo): JSONObject {
        val o = JSONObject()
        o.put("id", v.id)
        o.put("title", v.title)
        o.put("brief", v.brief)
        o.put("length", v.lengthSeconds)
        o.put("source", v.source.name)
        o.put("ambassadorId", v.ambassadorId)
        o.put("sourceName", v.sourceName)
        o.put("platforms", platformsToJson(v.platforms))
        val apps = JSONArray()
        for (id in v.appIds) apps.put(id)
        o.put("appIds", apps)
        val channels = JSONArray()
        for (c in v.channels) channels.put(c.name)
        o.put("channels", channels)
        o.put("startDay", v.startDayKey)
        o.put("created", v.createdMillis)
        o.put("status", v.status.name)
        if (v.script != null) o.put("script", scriptToJson(v.script))
        o.put("scriptWaiting", v.scriptWaiting)
        o.put("scriptAttempts", v.scriptAttempts)
        o.put("live", v.liveMillis)
        o.put("adverts", v.advertCount)
        return o
    }

    private fun videoFromJson(o: JSONObject): PromoVideo? {
        val id = o.optString("id", "")
        val title = o.optString("title", "")
        val startDay = o.optString("startDay", "")
        if (id.isEmpty() || title.isEmpty() || startDay.isEmpty()) return null
        val source = runCatching { PromoSource.valueOf(o.optString("source", "AMBASSADOR")) }
            .getOrDefault(PromoSource.AMBASSADOR)
        val status = runCatching { PromoStatus.valueOf(o.optString("status", "PLANNED")) }
            .getOrDefault(PromoStatus.PLANNED)
        val appIds = ArrayList<String>()
        val aa = o.optJSONArray("appIds")
        if (aa != null) for (i in 0 until aa.length()) aa.optString(i, "").takeIf { it.isNotEmpty() }?.let { appIds.add(it) }
        val channels = ArrayList<Channel>()
        val cc = o.optJSONArray("channels")
        if (cc != null) {
            for (i in 0 until cc.length()) {
                runCatching { Channel.valueOf(cc.optString(i, "")) }.getOrNull()?.let { channels.add(it) }
            }
        }
        return PromoVideo(
            id = id,
            title = title,
            brief = o.optString("brief", ""),
            lengthSeconds = o.optInt("length", 30),
            source = source,
            ambassadorId = o.optString("ambassadorId", ""),
            sourceName = o.optString("sourceName", ""),
            platforms = platformsFromJson(o.optJSONArray("platforms")),
            appIds = appIds,
            channels = channels,
            startDayKey = startDay,
            createdMillis = o.optLong("created"),
            status = status,
            script = scriptFromJson(o.optJSONObject("script")),
            scriptWaiting = o.optBoolean("scriptWaiting", false),
            scriptAttempts = o.optInt("scriptAttempts", 0).coerceIn(0, PromoEngine.MAX_ATTEMPTS),
            liveMillis = o.optLong("live"),
            advertCount = o.optInt("adverts", 0)
        )
    }
}
