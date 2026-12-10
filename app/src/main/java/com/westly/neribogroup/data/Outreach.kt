package com.westly.neribogroup.data

import java.util.UUID

/** WAITING: saved, Claude has not answered yet. REPLIED: the reply is in. FAILED: Claude's answers were refused 3 times. */
enum class OutreachStatus { WAITING, REPLIED, FAILED }

/**
 * One of YOUR later messages in a thread (a reply to the person's reply) and the answer Claude writes to it.
 * Fictional, like the first email: it is only saved.
 */
data class OutreachFollowUp(
    val id: String = UUID.randomUUID().toString(),
    val body: String,
    val createdMillis: Long,
    val status: OutreachStatus = OutreachStatus.WAITING,
    val replyName: String = "",
    val replyBody: String = "",
    val repliedMillis: Long = 0L,
    val attempts: Int = 0
)

/**
 * One outreach email. It is NEVER really sent: it is only saved, and at a later roll Claude writes the reply
 * that the person would send back. Everything here is fictional.
 */
data class OutreachEmail(
    val id: String = UUID.randomUUID().toString(),
    val toName: String,
    val toEmail: String,
    val subject: String,
    val body: String,
    val createdMillis: Long,
    val status: OutreachStatus = OutreachStatus.WAITING,
    /** The name the reply is signed with. */
    val replyName: String = "",
    val replyBody: String = "",
    val repliedMillis: Long = 0L,
    /** How many of Claude's answers were refused so far (0 to 3). The next job key depends on it. */
    val attempts: Int = 0,
    /** Your later messages in this thread, oldest first, each with its own reply. Empty for a one-message email. */
    val followUps: List<OutreachFollowUp> = emptyList()
)

object OutreachRules {

    const val MAX_KEPT = 300
    const val MAX_ATTEMPTS = 3
    const val MAX_SUBJECT = 120
    const val MAX_BODY = 2000
    const val MAX_NAME = 60
    /** At most this many later messages of yours in one thread. */
    const val MAX_FOLLOW_UPS = 20

    const val DEFAULT_SUBJECT = "Hello from Neribo Group Limited"

    /** The starter message. It is only a template: the owner can change every word before saving. */
    fun template(toName: String): String {
        val name = toName.trim()
        val greeting = if (name.isEmpty()) "Hello," else "Hello $name,"
        return greeting + "\n\n" +
            "Thank you for using Deploy Neribo. We'd like to know more about you. What do you do professionally, " +
            "what are your main skills and how many years of experience do you have? Would you be open to working " +
            "with Neribo Group Limited?\n\n" +
            "Warm regards,\nWestly Ibiese\nCEO, Neribo Group Limited"
    }

    /** Simple check: one at sign, a dot in the part after it, no spaces. */
    fun emailError(email: String): String? {
        val e = email.trim()
        if (e.isEmpty()) return "Type the email address."
        if (e.length > 120) return "The email address is too long."
        if (e.any { it.isWhitespace() }) return "The email address cannot have spaces."
        val at = e.indexOf('@')
        if (at < 1 || at != e.lastIndexOf('@')) return "The email address needs one @ sign."
        val domain = e.substring(at + 1)
        if (!domain.contains('.') || domain.startsWith('.') || domain.endsWith('.') || domain.contains("..")) {
            return "The part after @ does not look right."
        }
        return null
    }

    fun error(toName: String, toEmail: String, subject: String, body: String): String? {
        emailError(toEmail)?.let { return it }
        if (toName.trim().length > MAX_NAME) return "The name can have at most $MAX_NAME letters."
        if (subject.trim().length < 3) return "Type a subject (at least 3 letters)."
        if (subject.trim().length > MAX_SUBJECT) return "The subject can have at most $MAX_SUBJECT letters."
        if (body.trim().length < 10) return "Type the message (at least 10 letters)."
        if (body.trim().length > MAX_BODY) return "The message can have at most $MAX_BODY letters."
        return null
    }

    /** What Claude is told about who the email goes to: the name, or the first part of the address. */
    fun nameHint(mail: OutreachEmail): String {
        val name = mail.toName.trim()
        if (name.isNotEmpty()) return name
        return mail.toEmail.trim().substringBefore('@').replace('.', ' ').replace('_', ' ').replace('-', ' ').take(40)
    }

    /** Saves a new email as WAITING. Returns [data] unchanged when it is not allowed. */
    fun add(data: PromoData, toName: String, toEmail: String, subject: String, body: String, now: Long): PromoData {
        if (error(toName, toEmail, subject, body) != null) return data
        val mail = OutreachEmail(
            toName = toName.trim(),
            toEmail = toEmail.trim(),
            subject = subject.trim(),
            body = body.trim(),
            createdMillis = now
        )
        var list = listOf(mail) + data.outreach
        if (list.size > MAX_KEPT) {
            // Drop the oldest finished ones first; a waiting email is never dropped.
            val overflow = list.size - MAX_KEPT
            val dropIds = list.asReversed().filter { !isBusy(it) }.take(overflow).map { it.id }.toSet()
            list = list.filter { it.id !in dropIds }
        }
        return data.copy(outreach = list)
    }

    fun delete(data: PromoData, id: String): PromoData = data.copy(outreach = data.outreach.filter { it.id != id })

    /** True while Claude still owes an answer in this thread (the first email or a later message). */
    fun isBusy(mail: OutreachEmail): Boolean =
        mail.status == OutreachStatus.WAITING || mail.followUps.any { it.status == OutreachStatus.WAITING }

    /** True when something in this thread could not be answered. */
    fun isFailed(mail: OutreachEmail): Boolean =
        mail.status == OutreachStatus.FAILED || mail.followUps.any { it.status == OutreachStatus.FAILED }

    /** The Reply button is shown only when the person has answered everything so far. */
    fun canReply(mail: OutreachEmail): Boolean =
        mail.status == OutreachStatus.REPLIED &&
            mail.followUps.all { it.status == OutreachStatus.REPLIED } &&
            mail.followUps.size < MAX_FOLLOW_UPS

    fun followUpError(body: String): String? {
        if (body.trim().length < 3) return "Type your message (at least 3 letters)."
        if (body.trim().length > MAX_BODY) return "The message can have at most $MAX_BODY letters."
        return null
    }

    /** Adds your reply to a thread as WAITING. Returns [data] unchanged when it is not allowed. */
    fun addFollowUp(data: PromoData, mailId: String, body: String, now: Long): PromoData {
        if (followUpError(body) != null) return data
        var added = false
        val list = data.outreach.map {
            if (it.id == mailId && canReply(it)) {
                added = true
                it.copy(followUps = it.followUps + OutreachFollowUp(body = body.trim(), createdMillis = now))
            } else {
                it
            }
        }
        return if (added) data.copy(outreach = list) else data
    }

    /** "Try again" after FAILED: waits for Claude once more (the first email and any later message that failed). */
    fun retry(data: PromoData, id: String): PromoData = data.copy(
        outreach = data.outreach.map {
            if (it.id != id) {
                it
            } else {
                val first = if (it.status == OutreachStatus.FAILED) it.copy(status = OutreachStatus.WAITING, attempts = 0) else it
                first.copy(
                    followUps = first.followUps.map { f ->
                        if (f.status == OutreachStatus.FAILED) f.copy(status = OutreachStatus.WAITING, attempts = 0) else f
                    }
                )
            }
        }
    )

    /** One of Claude's answers to a later message was refused (or its job is gone): new job key, or FAILED. */
    fun withFollowUpAttemptUsed(data: PromoData, mailId: String, followUpId: String): PromoData = data.copy(
        outreach = data.outreach.map { m ->
            if (m.id != mailId) {
                m
            } else {
                m.copy(
                    followUps = m.followUps.map {
                        if (it.id != followUpId || it.status != OutreachStatus.WAITING) {
                            it
                        } else {
                            val used = it.attempts + 1
                            if (used >= MAX_ATTEMPTS) it.copy(attempts = used, status = OutreachStatus.FAILED) else it.copy(attempts = used)
                        }
                    }
                )
            }
        }
    )

    /** Puts Claude's answer to a later message in. Nothing changes when it is not WAITING any more. */
    fun withFollowUpReply(
        data: PromoData,
        mailId: String,
        followUpId: String,
        replyName: String,
        replyBody: String,
        now: Long
    ): PromoData = data.copy(
        outreach = data.outreach.map { m ->
            if (m.id != mailId) {
                m
            } else {
                m.copy(
                    followUps = m.followUps.map {
                        if (it.id == followUpId && it.status == OutreachStatus.WAITING) {
                            it.copy(
                                status = OutreachStatus.REPLIED,
                                replyName = replyName.trim(),
                                replyBody = replyBody.trim(),
                                repliedMillis = now
                            )
                        } else {
                            it
                        }
                    }
                )
            }
        }
    )

    /** One of Claude's answers was refused (or its job is gone): the next job gets a new key, or the email FAILED. */
    fun withAttemptUsed(data: PromoData, id: String): PromoData = data.copy(
        outreach = data.outreach.map {
            if (it.id != id || it.status != OutreachStatus.WAITING) {
                it
            } else {
                val used = it.attempts + 1
                if (used >= MAX_ATTEMPTS) it.copy(attempts = used, status = OutreachStatus.FAILED) else it.copy(attempts = used)
            }
        }
    )

    /** Puts Claude's reply in. Nothing changes when the email is not WAITING any more (so it is never added twice). */
    fun withReply(data: PromoData, id: String, replyName: String, replyBody: String, now: Long): PromoData = data.copy(
        outreach = data.outreach.map {
            if (it.id == id && it.status == OutreachStatus.WAITING) {
                it.copy(
                    status = OutreachStatus.REPLIED,
                    replyName = replyName.trim(),
                    replyBody = replyBody.trim(),
                    repliedMillis = now
                )
            } else {
                it
            }
        }
    )

    private fun hasForbidden(text: String): Boolean {
        val t = text.lowercase()
        return t.contains('@') || t.contains("http") || t.contains("www.")
    }

    /** Null when Claude's reply may be used; otherwise a short reason. The server schema is not trusted alone. */
    fun replyProblem(replyName: String, replyBody: String): String? {
        val n = replyName.trim()
        val b = replyBody.trim()
        if (n.length < 2 || n.length > MAX_NAME) return "reply name length"
        if (b.length < 30 || b.length > 1500) return "reply length"
        if (hasForbidden(n) || hasForbidden(b)) return "email or web address in the reply"
        return null
    }
}
