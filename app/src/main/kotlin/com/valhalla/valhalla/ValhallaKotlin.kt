// SPDX-License-Identifier: MIT
// The names here are fixed by the native library of valhalla-mobile (https://github.com/Rallista/valhalla-mobile).
package com.valhalla.valhalla

import com.valhalla.valhalla.http.ValhallaHttpClient

/** The door to the Valhalla routing engine. Throws UnsatisfiedLinkError on first use when it does not load on this device. */
class ValhallaKotlin {
    external fun createActor(configPath: String, httpClient: ValhallaHttpClient?): Long

    external fun deleteActor(handle: Long)

    /** Request and answer are JSON in UTF-8. Errors come back as JSON too. */
    external fun route(handle: Long, request: ByteArray): ByteArray

    private companion object {
        init {
            System.loadLibrary("valhalla-wrapper")
        }
    }
}
