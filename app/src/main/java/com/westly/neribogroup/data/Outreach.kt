package com.westly.neribogroup.data

import java.util.UUID

/** WAITING: saved, Claude has not answered yet. REPLIED: the reply is in. FAILED: Claude's answers were refused 3 times. */
enum class OutreachStatus { WAITING, REPLIED, FAILED }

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
    val attempts: Int = 0
)

object OutreachRules {

    const val MAX_KEPT = 300
    const val MAX_ATTEMPTS = 3
    const val MAX_SUBJECT = 120
    const val MAX_BODY = 2000
    const val MAX_NAME = 60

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
            val dropIds = list.asReversed().filter { it.status != OutreachStatus.WAITING }.take(overflow).map { it.id }.toSet()
            list = list.filter { it.id !in dropIds }
        }
        return data.copy(outreach = list)
    }

    fun delete(data: PromoData, id: String): PromoData = data.copy(outreach = data.outreach.filter { it.id != id })

    /** "Try again" after FAILED: waits for Claude once more. */
    fun retry(data: PromoData, id: String): PromoData = data.copy(
        outreach = data.outreach.map {
            if (it.id == id && it.status == OutreachStatus.FAILED) it.copy(status = OutreachStatus.WAITING, attempts = 0) else it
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
