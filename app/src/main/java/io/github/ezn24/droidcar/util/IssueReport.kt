package io.github.ezn24.droidcar.util

import java.net.URLEncoder

/**
 * New-issue links with the repository's issue forms filled in (one-tap report, 2026-12-07). GitHub fills a form field
 * from a query parameter named after its `id` (the forms in `.github/ISSUE_TEMPLATE`); a dropdown takes the option's text.
 * The log does not go into the link (links are cut around 8 KB): the caller copies it to the clipboard or exports it,
 * and the log field only says where it is. Pure, unit tested.
 */
object IssueReport {
    const val NEW_ISSUE = "https://github.com/ezn24/DroidCar/issues/new"

    enum class Kind(
        val template: String,
    ) {
        CONNECTION("connection.yml"),
        BUG("bug.yml"),
        FEATURE("feature.yml"),
    }

    /** Field values; blank ones are left out so the form keeps its placeholder. */
    data class Fields(
        val protocol: String = "",
        val car: String = "",
        val phone: String = "",
        val version: String = "",
        val logNote: String = "",
        /** The log was exported as a file: the note goes into the form's file field, the pasted-log field stays empty. */
        val logIsFile: Boolean = false,
    )

    fun url(
        kind: Kind,
        fields: Fields,
    ): String {
        val params = ArrayList<Pair<String, String>>()
        params += "template" to kind.template
        when (kind) {
            Kind.CONNECTION, Kind.BUG -> {
                if (kind == Kind.CONNECTION && fields.car.isNotBlank()) params += "title" to "[Connection] ${fields.car}: "
                params += "protocol" to fields.protocol
                params += "car" to fields.car
                params += "phone" to fields.phone
                params += "version" to fields.version
                // The Log field shows as a code block (render: text); a file link must sit in log_file to stay clickable
                params += (if (fields.logIsFile) "log_file" else "log") to fields.logNote
            }
            Kind.FEATURE -> params += "car" to fields.car
        }
        return NEW_ISSUE + "?" +
            params
                .filter { it.second.isNotBlank() }
                .joinToString("&") { (k, v) -> "$k=${encode(v)}" }
    }

    /** Dropdown text of the forms' Protocol field. */
    fun protocolLabel(name: String): String =
        when (name) {
            "CARPLAY" -> "CarPlay"
            "ANDROID_AUTO" -> "Android Auto"
            "CARLIFE" -> "CarLife"
            "CARLINK" -> "CarLink (ICCOA)"
            else -> ""
        }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
