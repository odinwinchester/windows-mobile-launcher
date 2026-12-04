package com.odinwinchester.windowshome

import org.json.JSONArray

/** JSON persistence for the ordered shared-photo sequence. */
internal object SharedPhotoSequenceCodec {
    fun encode(photos: List<String>): String = JSONArray().apply {
        photos.map(String::trim).filter(String::isNotEmpty).distinct().forEach { put(it) }
    }.toString()

    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                array.getString(index).trim().takeIf(String::isNotEmpty)
            }.distinct()
        }.getOrDefault(emptyList())
    }

    fun isValid(raw: String): Boolean = runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).all { index ->
            array.get(index) is String && array.getString(index).isNotBlank()
        }
    }.getOrDefault(false)
}
