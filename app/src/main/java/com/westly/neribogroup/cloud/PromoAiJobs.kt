package com.westly.neribogroup.cloud

import com.westly.neribogroup.data.AdvertEngine
import com.westly.neribogroup.data.Channel
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.OutreachEmail
import com.westly.neribogroup.data.OutreachFollowUp
import com.westly.neribogroup.data.OutreachRules
import com.westly.neribogroup.data.PromoEngine
import com.westly.neribogroup.data.PromoScene
import com.westly.neribogroup.data.PromoScript
import com.westly.neribogroup.data.PromoSource
import com.westly.neribogroup.data.PromoVideo
import com.westly.neribogroup.data.dayKey
import org.json.JSONArray
import org.json.JSONObject

/** One outreach-reply or promo-script job as read from the cloud. */
class PromoRow(
    val id: String,
    val dedupeKey: String,
    val kind: String,
    val status: String,
    val result: JSONObject?
)

/** The check of one reply from Claude. */
class ReplyCheck(val ok: Boolean, val reason: String, val name: String, val body: String)

/** The check of one script from Claude. */
class ScriptCheck(val ok: Boolean, val reason: String, val script: PromoScript?)

/**
 * Outreach Mail and Promo Studio: the jobs Claude answers at "roll next". Nothing here touches the network, the
 * phone or the ledger. Each waiting email or script has its own job; the job key carries an attempt number, so a
 * refused answer is asked again with a fresh key (up to 3 times). Email addresses are never put in a job and
 * never accepted in an answer: the app attaches the address itself.
 */
object PromoAiRules {

    const val REPLY_KIND = "OUTREACH_REPLY"
    const val SCRIPT_KIND = "PROMO_SCRIPT"

    /** Not real apps: only the names under which the jobs wait in the cloud. */
    const val REPLY_APP_ID = "outreach-mail"
    const val SCRIPT_APP_ID = "promo-studio"

    /** After the software roll (50) and before the case stories (90) and the dice (100). */
    const val PRIORITY = 60

    /** At most this many jobs are put in the cloud in one pass. */
    const val MAX_PUBLISH_PER_PASS = 20

    fun replyKey(id: String, attempt: Int): String = "outreach:$id:$attempt"
    fun followUpKey(mailId: String, followUpId: String, attempt: Int): String = "outreach:$mailId:f$followUpId:$attempt"
    fun scriptKey(id: String, attempt: Int): String = "promo:$id:$attempt"

    private fun text(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key, "")

    /** Reads the reply and script rows of a list_jobs answer. */
    fun parseRows(json: JSONObject): List<PromoRow> {
        val array = json.optJSONArray("jobs") ?: return emptyList()
        val rows = ArrayList<PromoRow>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val kind = text(o, "kind")
            if (kind != REPLY_KIND && kind != SCRIPT_KIND) continue
            val id = text(o, "id")
            val key = text(o, "dedupe_key")
            if (id.isEmpty() || key.isEmpty()) continue
            rows.add(PromoRow(id, key, kind, text(o, "status"), o.optJSONObject("result")))
        }
        return rows
    }

    private fun str(min: Int, max: Int): JSONObject =
        JSONObject().put("type", "string").put("minLength", min).put("maxLength", max)

    private fun int(min: Long, max: Long): JSONObject =
        JSONObject().put("type", "integer").put("minimum", min).put("maximum", max)

    private fun forbidden(text: String): Boolean {
        val t = text.lowercase()
        return t.contains('@') || t.contains("http") || t.contains("www.")
    }

    // ---------------------------------------------------------------------------------------------
    // Outreach reply
    // ---------------------------------------------------------------------------------------------

    const val REPLY_INSTRUCTIONS =
        "This is a fictional exercise. A company, Neribo Group Limited, sent the email in `email` to a person. " +
            "You write the reply that this person would send back. " +
            "1. Answer exactly what the email says or asks, in the order it asks. If it asks about profession, " +
            "skills and years of experience, give a believable and specific answer (a real-sounding profession, " +
            "2 to 5 skills, a number of years that fits the profession). If it asks whether they are open to working " +
            "together, answer that too. If the email is about something else (an offer, a price, a question, a " +
            "complaint, a thank-you), reply to that, not to a template. Never ignore a question. " +
            "2. The replier is a different person each time. Use recipient.nameHint for the name when it looks like " +
            "a real name, otherwise invent a natural name. Vary the mood: some people are keen, some polite but " +
            "unsure, some ask a question back, some decline. Keep it realistic for a Nigerian professional unless the " +
            "email suggests another country. " +
            "3. Write a normal email: a greeting, 2 to 4 short paragraphs, a closing line, then the replier's name. " +
            "4. Do not write any email address, phone number, web address or the at sign anywhere. " +
            "5. Do not mention that this is fictional, an exercise, an AI, a job, dice or any rule of the system. " +
            "6. Submit {replyName, body}. replyName is only the replier's name. body is the whole reply, 30 to 1500 letters."

    const val FOLLOW_UP_INSTRUCTIONS =
        "This is a fictional exercise. A company, Neribo Group Limited, is writing back and forth with one person. " +
            "`earlierMessages` is the conversation so far, oldest first (from is company or person). `email` is the " +
            "newest message from the company. You write the reply that this person would send back. " +
            "1. You are the SAME person who wrote the earlier replies: use the same name (the person's name in " +
            "earlierMessages), the same profession, skills, city and years of experience, and the same mood unless " +
            "the new message gives a reason to change it. Never contradict what the person already said. " +
            "2. Answer exactly what the newest message says or asks, in the order it asks. If it makes an offer, " +
            "answer the offer (accept, ask a question about the details, negotiate politely or decline). If it asks " +
            "for something, give a believable answer. Never ignore a question. " +
            "3. Write a normal email: a greeting, 1 to 3 short paragraphs, a closing line, then the person's name. " +
            "4. Do not write any email address, phone number, web address or the at sign anywhere. " +
            "5. Do not mention that this is fictional, an exercise, an AI, a job, dice or any rule of the system. " +
            "6. Submit {replyName, body}. replyName is only the replier's name. body is the whole reply, 30 to 1500 letters."

    fun replySchema(): JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("replyName", str(2, 60)).put("body", str(30, 1500)))
        .put("required", JSONArray().put("replyName").put("body"))
        .put("additionalProperties", false)

    fun buildReplyJob(ledger: Ledger, mail: OutreachEmail, now: Long): JSONObject {
        val ambassadors = JSONArray()
        for (a in ledger.promo.ambassadors.take(5)) ambassadors.put(a.name)
        val context = JSONObject()
            .put("job", REPLY_KIND)
            .put("company", ledger.company.name)
            .put("recipient", JSONObject().put("nameHint", OutreachRules.nameHint(mail)))
            .put("email", JSONObject().put("subject", mail.subject).put("body", mail.body))
            .put("companyAmbassadors", ambassadors)
            .put("instructions", REPLY_INSTRUCTIONS)
        return JSONObject()
            .put("dedupe_key", replyKey(mail.id, mail.attempts + 1))
            .put("kind", REPLY_KIND)
            .put("app_id", REPLY_APP_ID)
            .put("day_key", dayKey(now))
            .put("priority", PRIORITY)
            .put("sort_order", 0)
            .put("context", context)
            .put("result_schema", replySchema())
    }

    /** The job for one later message of the owner in a thread. Claude gets the whole conversation so far. */
    fun buildFollowUpJob(ledger: Ledger, mail: OutreachEmail, followUp: OutreachFollowUp, now: Long): JSONObject {
        val ambassadors = JSONArray()
        for (a in ledger.promo.ambassadors.take(5)) ambassadors.put(a.name)
        val earlier = JSONArray()
        earlier.put(JSONObject().put("from", "company").put("subject", mail.subject).put("body", mail.body))
        if (mail.replyBody.isNotBlank()) {
            earlier.put(JSONObject().put("from", "person").put("name", mail.replyName).put("body", mail.replyBody))
        }
        for (f in mail.followUps) {
            if (f.id == followUp.id) break
            if (f.status != com.westly.neribogroup.data.OutreachStatus.REPLIED) continue
            earlier.put(JSONObject().put("from", "company").put("body", f.body))
            earlier.put(JSONObject().put("from", "person").put("name", f.replyName).put("body", f.replyBody))
        }
        val who = if (mail.replyName.isNotBlank()) mail.replyName else OutreachRules.nameHint(mail)
        val context = JSONObject()
            .put("job", REPLY_KIND)
            .put("company", ledger.company.name)
            .put("recipient", JSONObject().put("nameHint", who))
            .put("earlierMessages", earlier)
            .put("email", JSONObject().put("subject", "Re: " + mail.subject).put("body", followUp.body))
            .put("companyAmbassadors", ambassadors)
            .put("instructions", FOLLOW_UP_INSTRUCTIONS)
        return JSONObject()
            .put("dedupe_key", followUpKey(mail.id, followUp.id, followUp.attempts + 1))
            .put("kind", REPLY_KIND)
            .put("app_id", REPLY_APP_ID)
            .put("day_key", dayKey(now))
            .put("priority", PRIORITY)
            .put("sort_order", 0)
            .put("context", context)
            .put("result_schema", replySchema())
    }

    /** Never trusts the server alone. */
    fun checkReply(result: JSONObject?): ReplyCheck {
        if (result == null) return ReplyCheck(false, "no answer", "", "")
        val name = result.opt("replyName") as? String ?: return ReplyCheck(false, "replyName is not text", "", "")
        val body = result.opt("body") as? String ?: return ReplyCheck(false, "body is not text", "", "")
        val problem = OutreachRules.replyProblem(name, body)
        if (problem != null) return ReplyCheck(false, problem, "", "")
        return ReplyCheck(true, "", name.trim(), body.trim())
    }

    // ---------------------------------------------------------------------------------------------
    // Promo script
    // ---------------------------------------------------------------------------------------------

    const val SCRIPT_INSTRUCTIONS =
        "This is a fictional exercise. Write the script of a short promotional video for a company. " +
            "1. The video is `lengthSeconds` long. Write 3 to 8 scenes whose `seconds` add up to lengthSeconds " +
            "(a difference of up to 3 seconds is accepted). " +
            "2. Every scene has: visual (what the camera shows), voiceOver (what is said, in everyday words) and " +
            "onScreen (a very short text on screen, or an empty text). " +
            "3. The video is presented by the person or brand in source. If source.type is ambassador, the " +
            "ambassador speaks in the first person and may mention their follower total once. If source.type is " +
            "ownAccounts, the company speaks and may mention its follower total once. Use only the follower " +
            "numbers given. " +
            "4. The video promotes the apps in `apps` (all of them, or the main ones if there are many) on the " +
            "channels in `channels`. Fit the brief and the title. " +
            "5. End with a clear call to action (callToAction, 3 to 100 letters) and write a social media caption " +
            "(caption, 10 to 220 letters, hashtags allowed). " +
            "6. Do not write any email address, web address or the at sign anywhere. Do not invent prices, awards or " +
            "statistics. Do not mention fiction, AI, jobs, dice or any rule of the system. " +
            "7. Submit {scenes, callToAction, caption}."

    fun scriptSchema(): JSONObject {
        val scene = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("seconds", int(1, 30))
                    .put("visual", str(8, 200))
                    .put("voiceOver", str(5, 240))
                    .put("onScreen", str(0, 80))
            )
            .put("required", JSONArray().put("seconds").put("visual").put("voiceOver").put("onScreen"))
            .put("additionalProperties", false)
        return JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("scenes", JSONObject().put("type", "array").put("minItems", 3).put("maxItems", 8).put("items", scene))
                    .put("callToAction", str(3, 100))
                    .put("caption", str(10, 220))
            )
            .put("required", JSONArray().put("scenes").put("callToAction").put("caption"))
            .put("additionalProperties", false)
    }

    fun buildScriptJob(ledger: Ledger, video: PromoVideo, now: Long): JSONObject {
        val targets = PromoEngine.targets(ledger, video.appIds, video.channels)
        val apps = JSONArray()
        for (n in targets.map { it.first.name }.distinct().take(8)) apps.put(n)
        val channels = JSONArray()
        for (c in targets.map { it.second }.distinct()) channels.put(c.label)
        val platforms = JSONArray()
        for (p in video.platforms) platforms.put(JSONObject().put("name", p.name).put("followers", p.followers))
        val source = JSONObject()
            .put("type", if (video.source == PromoSource.OWN) "ownAccounts" else "ambassador")
            .put("name", video.sourceName)
            .put("platforms", platforms)
            .put("totalFollowers", video.totalFollowers)
            .put("totalFollowersShort", AdvertEngine.compactFollowers(video.totalFollowers))
        val context = JSONObject()
            .put("job", SCRIPT_KIND)
            .put("company", ledger.company.name)
            .put("title", video.title)
            .put("brief", video.brief)
            .put("lengthSeconds", video.lengthSeconds)
            .put("source", source)
            .put("apps", apps)
            .put("channels", channels)
            .put("instructions", SCRIPT_INSTRUCTIONS)
        return JSONObject()
            .put("dedupe_key", scriptKey(video.id, video.scriptAttempts + 1))
            .put("kind", SCRIPT_KIND)
            .put("app_id", SCRIPT_APP_ID)
            .put("day_key", dayKey(now))
            .put("priority", PRIORITY)
            .put("sort_order", 1)
            .put("context", context)
            .put("result_schema", scriptSchema())
    }

    private fun whole(v: Any?): Int? {
        val n = v as? Number ?: return null
        val d = n.toDouble()
        if (d != Math.floor(d)) return null
        return d.toInt()
    }

    /** Never trusts the server alone: the scenes must add up to the video length (within 3 seconds). */
    fun checkScript(result: JSONObject?, lengthSeconds: Int): ScriptCheck {
        fun no(reason: String) = ScriptCheck(false, reason, null)
        if (result == null) return no("no answer")
        val array = result.opt("scenes") as? JSONArray ?: return no("scenes is not a list")
        if (array.length() < 3 || array.length() > 8) return no("scene count")
        val scenes = ArrayList<PromoScene>()
        var sum = 0
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: return no("scene $i is not an object")
            val seconds = whole(o.opt("seconds")) ?: return no("scene $i seconds")
            if (seconds < 1 || seconds > 30) return no("scene $i seconds range")
            val visual = (o.opt("visual") as? String)?.trim() ?: return no("scene $i visual")
            val voice = (o.opt("voiceOver") as? String)?.trim() ?: return no("scene $i voiceOver")
            val onScreen = (o.opt("onScreen") as? String)?.trim() ?: return no("scene $i onScreen")
            if (visual.length < 8 || visual.length > 200) return no("scene $i visual length")
            if (voice.length < 5 || voice.length > 240) return no("scene $i voiceOver length")
            if (onScreen.length > 80) return no("scene $i onScreen length")
            if (forbidden(visual) || forbidden(voice) || forbidden(onScreen)) return no("email or web address in scene $i")
            sum += seconds
            scenes.add(PromoScene(seconds, visual, voice, onScreen))
        }
        if (Math.abs(sum - lengthSeconds) > 3) return no("scenes add up to $sum seconds, not $lengthSeconds")
        val cta = (result.opt("callToAction") as? String)?.trim() ?: return no("callToAction")
        val caption = (result.opt("caption") as? String)?.trim() ?: return no("caption")
        if (cta.length < 3 || cta.length > 100) return no("callToAction length")
        if (caption.length < 10 || caption.length > 220) return no("caption length")
        if (forbidden(cta) || forbidden(caption)) return no("email or web address in the caption")
        return ScriptCheck(true, "", PromoScript(scenes, cta, caption, true))
    }

    /** The channels in plain words, for the screens. */
    fun channelLabels(channels: List<Channel>): String =
        if (channels.isEmpty()) "all channels" else channels.joinToString(", ") { it.label }
}
