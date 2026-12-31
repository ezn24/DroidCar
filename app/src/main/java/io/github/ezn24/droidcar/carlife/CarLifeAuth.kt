/*
 * Ported from FT (https://github.com/OneAboveAll1964/ft-app), Copyright 2026 OneAboveAll1964,
 * licensed under the Apache License, Version 2.0; see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carlife

import java.security.MessageDigest

/**
 * Answers a head unit's sign-in check (HU_AUTHEN_REQUEST). SAIC's Roewe i5 and others send "2.0;" and a token, usually
 * their clock, and cut the link a few seconds after a wrong answer. Baidu's app replies with the MD5 of "CARLIFE" +
 * brand + model + sdk + token in lowercase hex, the first three exactly as sent in MD_INFO (formula and test vector from
 * HeadSwap's notes, through FT). Other checks are signed with a private key of Baidu's, which nobody else has.
 */
internal object CarLifeAuth {
    /** The reply to [random], null when it is not the "2.0;<token>" form. */
    fun answer(
        random: String,
        brand: String,
        model: String,
        sdk: String,
    ): String? {
        val parts = random.split(';')
        if (parts.size < 2 || parts[0] != "2.0" || parts[1].isEmpty()) return null
        return MessageDigest
            .getInstance("MD5")
            .digest("CARLIFE$brand$model$sdk${parts[1]}".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /**
     * Whether to ask for content encryption although the car did not: only a car that said nothing about it. A feature list
     * without the entry is an answer (the Roewe got a key request while it still waited for the sign-in).
     */
    fun mayProbeEncryption(features: Map<String, Int>): Boolean = features.isEmpty()
}
