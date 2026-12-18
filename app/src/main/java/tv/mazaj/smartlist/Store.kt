package tv.mazaj.smartlist

import android.content.Context
import java.io.File

data class Channel(val name: String, val url: String, val group: String)

class Group(val name: String, val channels: List<Channel>)

/** Reads an M3U list: every channel's `group-title` (or `#EXTGRP`) decides its group. */
object M3u {
    private val ATTR = Regex("([\\w-]+)=\"([^\"]*)\"")

    fun parse(text: String): List<Group> {
        val out = LinkedHashMap<String, MutableList<Channel>>()
        var name = ""
        var group = ""
        var extGroup = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("﻿")
            when {
                line.startsWith("#EXTINF") -> {
                    val attrs = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    group = attrs["group-title"].orEmpty().trim()
                    val afterAttrs = line.substringAfterLast("\",", "").ifEmpty { line.substringAfter(',', "") }
                    name = afterAttrs.trim().ifEmpty { attrs["tvg-name"].orEmpty() }
                }
                line.startsWith("#EXTGRP:") -> extGroup = line.substring(8).trim()
                line.isEmpty() || line.startsWith("#") -> {}
                line.contains("://") -> {
                    val g = group.ifEmpty { extGroup }.ifEmpty { "أخرى" }
                    out.getOrPut(g) { ArrayList() }.add(Channel(name.ifEmpty { line }, line, g))
                    name = ""
                    group = ""
                }
            }
        }
        return out.map { Group(it.key, it.value) }
    }
}

/** The uploaded list lives on the TV as one file; it is parsed into memory when the app starts. */
object Store {
    @Volatile var groups: List<Group> = emptyList()
        private set

    private fun file(c: Context) = File(c.filesDir, "list.m3u")
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("sl", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val f = file(c)
        groups = if (f.exists()) runCatching { M3u.parse(f.readText()) }.getOrDefault(emptyList()) else emptyList()
    }

    /** Saves the list when it has at least one channel; returns how many channels it holds. */
    fun save(c: Context, text: String): Int {
        val g = M3u.parse(text)
        val n = g.sumOf { it.channels.size }
        if (n > 0) {
            file(c).writeText(text)
            groups = g
        }
        return n
    }

    var lastUrl: String
        get() = prefsOf?.getString("last", "").orEmpty()
        set(v) { prefsOf?.edit()?.putString("last", v)?.apply() }

    private var prefsOf: android.content.SharedPreferences? = null
    fun init(c: Context) { prefsOf = prefs(c) }
}
