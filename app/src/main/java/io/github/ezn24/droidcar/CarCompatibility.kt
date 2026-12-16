package io.github.ezn24.droidcar

import android.content.Context

/** Only share a workaround within a compatible platform. Never guess from the Bluetooth display name. */
internal enum class CarFamily {
    BMW_MGU,
    VW,
    GM_A2,
    OTHER,
    ;

    fun options(): List<HeadUnitProfile> =
        when (this) {
            BMW_MGU -> listOf(HeadUnitProfile.BMW_MGU_35_P)
            VW -> listOf(HeadUnitProfile.VW4211, HeadUnitProfile.VW3260)
            GM_A2 -> listOf(HeadUnitProfile.CADILLAC_A2LL)
            OTHER -> emptyList()
        }

    companion object {
        /** From the iAP2 identity joined as "maker model" (`KnownCars.Car.detail`, `HeadUnitIdentity.last`). */
        fun ofIdentity(text: String?): CarFamily {
            val joined = text?.trim()?.takeIf { it.isNotEmpty() } ?: return OTHER
            return of(joined.substringBeforeLast(' ', ""), joined.substringAfterLast(' '))
        }

        fun of(
            maker: String?,
            model: String?,
        ): CarFamily {
            val brand = maker?.trim()?.uppercase().orEmpty()
            val unit = model?.trim()?.uppercase().orEmpty()
            return when {
                brand in setOf("BMW", "BMW GROUP") && Regex("MGU[-_ ]?[0-9][A-Z0-9_-]*").matches(unit) -> BMW_MGU
                Regex("VW[0-9]{4}_?").matches(unit) -> VW
                brand == "GENERAL MOTORS" && Regex("A2[A-Z0-9]{2}").matches(unit) -> GM_A2
                else -> OTHER
            }
        }
    }
}

internal enum class CompatibilityFault { CONTROL, DECODER, AUDIO }

internal data class ProfileMemory(
    val good: HeadUnitProfile? = null,
    val pending: HeadUnitProfile? = null,
    val failed: Boolean = false,
    val previousFault: CompatibilityFault? = null,
) {
    fun candidate(
        family: CarFamily,
        native: HeadUnitProfile,
        fault: CompatibilityFault,
    ): HeadUnitProfile? {
        if (good != null || failed || pending != null || native != HeadUnitProfile.GENERIC) return null
        return when {
            family == CarFamily.BMW_MGU && fault == CompatibilityFault.CONTROL -> HeadUnitProfile.BMW_MGU_35_P
            family == CarFamily.GM_A2 && fault == CompatibilityFault.CONTROL -> HeadUnitProfile.CADILLAC_A2LL
            family == CarFamily.VW && fault == CompatibilityFault.DECODER -> HeadUnitProfile.VW4211
            family == CarFamily.VW && fault == CompatibilityFault.AUDIO -> HeadUnitProfile.VW3260
            else -> null
        }
    }

    fun outcome(
        family: CarFamily,
        native: HeadUnitProfile,
        attempt: HeadUnitProfile?,
        fault: CompatibilityFault?,
    ): ProfileMemory {
        if (fault == null) return ProfileMemory(good = attempt ?: HeadUnitProfile.GENERIC)
        if (attempt != null) {
            // A known working override survives a single interrupted session. Repeated failures restore native behaviour.
            if (attempt == good && previousFault != fault) return copy(previousFault = fault)
            return copy(good = good?.takeUnless { it == attempt }, failed = true, previousFault = null, pending = null)
        }
        val next = candidate(family, native, fault) ?: return this
        return if (previousFault == fault) copy(pending = next, previousFault = null) else copy(previousFault = fault)
    }
}

/** GENERIC as a stored success means preserve the entire original negotiation, including exact-model fixes. */
internal class CarCompatibility private constructor(
    private val context: Context,
    private val key: String,
    private val token: Long,
    val family: CarFamily,
    private val native: HeadUnitProfile,
    val attempt: HeadUnitProfile?,
    private val memory: ProfileMemory,
    private val log: (String) -> Unit,
) {
    @Volatile var attached = false

    @Volatile var control = false

    @Volatile var audioFault = false
    private var finished = false

    fun accepts(
        maker: String?,
        model: String?,
    ): Boolean {
        if (model.isNullOrBlank() || attempt == null) return false
        val brand =
            maker?.takeIf { it.isNotBlank() } ?: when (family) {
                CarFamily.BMW_MGU -> "BMW Group"
                CarFamily.GM_A2 -> "General Motors"
                else -> ""
            }
        val exact = HeadUnitProfile.identify(brand, model)
        return CarFamily.of(brand, model) == family && (exact == HeadUnitProfile.GENERIC || exact == attempt || exact == native)
    }

    fun observe(
        stable: Boolean,
        peerEnded: Boolean,
        hasVideo: Boolean,
        input: Boolean,
        syncRequests: Int,
        accepted: Boolean,
    ) {
        if (!attached || !hasVideo) return
        val fault =
            when {
                !input && syncRequests >= 3 && family == CarFamily.VW -> CompatibilityFault.DECODER
                audioFault && family == CarFamily.VW -> CompatibilityFault.AUDIO
                peerEnded && !control && !input -> CompatibilityFault.CONTROL
                stable && (input || control) -> null
                else -> return
            }
        synchronized(CarCompatibility) {
            val p = prefs(context)
            if (finished || p.getLong("token:$key", 0L) != token || (attempt != null && !accepted)) return
            finished = true
            val result = memory.outcome(family, native, attempt, fault)
            if (result == memory && attempt == null) return
            p
                .edit()
                .putString("good:$key", result.good?.name)
                .putString("next:$key", result.pending?.name)
                .putString("fault:$key", result.previousFault?.name)
                .putBoolean("blocked:$key", result.failed)
                .apply()
            log("COMPAT: family=$family result=${fault ?: "stable"} saved=${result.good} next=${result.pending} fallback=${result.failed}")
        }
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("carplay_compatibility", Context.MODE_PRIVATE)

        private fun profile(value: String?) = HeadUnitProfile.entries.firstOrNull { it.name == value }

        fun observeChanges(
            context: Context,
            key: String,
            onChange: () -> Unit,
        ): () -> Unit {
            val p = prefs(context)
            val listener =
                android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, field ->
                    if (field == null || field.endsWith(":$key")) onChange()
                }
            p.registerOnSharedPreferenceChangeListener(listener)
            return { p.unregisterOnSharedPreferenceChangeListener(listener) }
        }

        @Synchronized
        fun identify(
            context: Context,
            key: String,
            maker: String?,
            model: String?,
        ) {
            if (model.isNullOrBlank()) return
            val family = CarFamily.of(maker, model)
            val p = prefs(context)
            val identity = "${maker?.trim()}|${model.trim()}".uppercase()
            val old = p.getString("identity:$key", null)
            if (old != null && old != identity) forget(context, key)
            if (family != CarFamily.OTHER) p.edit().putString("family:$key", family.name).apply()
        }

        /** [identity]: the known car's "maker model", used while no session has stored the family (read only). */
        fun family(
            context: Context,
            key: String,
            identity: String? = null,
        ): CarFamily {
            val stored = prefs(context).getString("family:$key", null) ?: return CarFamily.ofIdentity(identity)
            return CarFamily.entries.firstOrNull { it.name == stored } ?: CarFamily.OTHER
        }

        /**
         * Records the family from a known car's identity when no session has stored it yet: cars that last projected
         * before this memory existed (the owner's MGU-35-P, 2026-12-14) were listed as OTHER, so the page hid them and
         * [select] refused their family's profile. Called when the owner picks a profile, never while drawing.
         */
        fun learnFamily(
            context: Context,
            key: String,
            identity: String?,
        ) {
            val p = prefs(context)
            if (p.contains("family:$key")) return
            val family = CarFamily.ofIdentity(identity)
            if (family != CarFamily.OTHER) p.edit().putString("family:$key", family.name).apply()
        }

        fun manual(
            context: Context,
            key: String,
        ) = profile(prefs(context).getString("manual:$key", null))

        fun saved(
            context: Context,
            key: String,
        ) = profile(prefs(context).getString("good:$key", null))

        fun pending(
            context: Context,
            key: String,
        ) = profile(prefs(context).getString("next:$key", null))

        @Synchronized
        fun select(
            context: Context,
            key: String,
            choice: HeadUnitProfile?,
            reset: Boolean = false,
        ) {
            val p = prefs(context)
            if (choice != null && choice != HeadUnitProfile.GENERIC && choice !in family(context, key).options()) return
            val edit = p.edit()
            if (reset) edit.remove("good:$key")
            edit
                .putLong("token:$key", p.getLong("token:$key", 0) + 1)
                .putString("manual:$key", choice?.name)
                .remove("next:$key")
                .remove("fault:$key")
                .remove("blocked:$key")
                .apply()
        }

        @Synchronized
        fun forget(
            context: Context,
            key: String,
        ) {
            val p = prefs(context)
            val edit = p.edit()
            for (field in listOf("family", "identity", "manual", "good", "next", "fault", "blocked")) edit.remove("$field:$key")
            edit.putLong("token:$key", p.getLong("token:$key", 0) + 1).apply()
        }

        @Synchronized
        fun begin(
            context: Context,
            key: String,
            maker: String?,
            model: String?,
            workedBefore: Boolean,
            log: (String) -> Unit,
        ): CarCompatibility? {
            val family = CarFamily.of(maker, model)
            val p = prefs(context)
            val identity = "${maker?.trim()}|${model?.trim()}".uppercase()
            val old = p.getString("identity:$key", null)
            if (model.isNullOrBlank()) return null
            if (old != null && old != identity) forget(context, key)
            if (family == CarFamily.OTHER) return null
            val native = HeadUnitProfile.identify(maker, model)
            val token = p.getLong("token:$key", 0L) + 1
            val good = saved(context, key) ?: HeadUnitProfile.GENERIC.takeIf { old == null && workedBefore }
            val manual = manual(context, key)
            val memory =
                ProfileMemory(
                    good,
                    failed = p.getBoolean("blocked:$key", false) || manual == HeadUnitProfile.GENERIC,
                    previousFault = CompatibilityFault.entries.firstOrNull { it.name == p.getString("fault:$key", null) },
                )
            val trial = manual ?: pending(context, key)
            val attempt = (trial ?: good)?.takeIf { it in family.options() }
            val edit =
                p
                    .edit()
                    .putLong("token:$key", token)
                    .putString("identity:$key", identity)
                    .putString("family:$key", family.name)
                    .putString("good:$key", good?.name)
            // Consume before starting. A crash or inconclusive run must not keep trying an unverified strategy.
            if (trial != null &&
                trial != HeadUnitProfile.GENERIC
            ) {
                edit.remove("next:$key").remove("manual:$key").putBoolean("blocked:$key", true)
            }
            edit.apply()
            log("COMPAT: family=$family native=$native selected=${attempt ?: "original"} trial=${trial != null}")
            return CarCompatibility(context, key, token, family, native, attempt, memory, log)
        }
    }
}
