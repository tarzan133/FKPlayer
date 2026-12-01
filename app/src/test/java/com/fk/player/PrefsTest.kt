package com.fk.player

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ma liste et reprises par compte, déconnexion, contenu de la sauvegarde. */
class PrefsTest {
    private class Fake(val m: MutableMap<String, Any?> = HashMap()) : SharedPreferences, SharedPreferences.Editor {
        override fun getAll(): MutableMap<String, *> = HashMap(m)
        override fun contains(k: String) = k in m
        override fun edit() = this
        override fun getString(k: String, d: String?) = m[k] as String? ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: Set<String>?) = m[k] as Set<String>? ?: d
        override fun getInt(k: String, d: Int) = m[k] as Int? ?: d
        override fun getLong(k: String, d: Long) = m[k] as Long? ?: d
        override fun getFloat(k: String, d: Float) = m[k] as Float? ?: d
        override fun getBoolean(k: String, d: Boolean) = m[k] as Boolean? ?: d
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        private fun set(k: String, v: Any?): Fake { m[k] = v; return this }
        override fun putString(k: String, v: String?) = set(k, v)
        override fun putStringSet(k: String, v: Set<String>?) = set(k, v)
        override fun putInt(k: String, v: Int) = set(k, v)
        override fun putLong(k: String, v: Long) = set(k, v)
        override fun putFloat(k: String, v: Float) = set(k, v)
        override fun putBoolean(k: String, v: Boolean) = set(k, v)
        override fun remove(k: String): Fake { m.remove(k); return this }
        override fun clear(): Fake { m.clear(); return this }
        override fun commit() = true
        override fun apply() {}
    }

    private fun login(s: String, u: String) { Prefs.newServer(s, u); Prefs.user = u; Prefs.pass = "x"; Prefs.mode = "xtream" }

    /** Box en 2.12 connectée chez A, avec Ma liste et une reprise. */
    private fun old() = Fake(hashMapOf("mode" to "xtream", "server" to "http://a.tv:80", "user" to "ua", "pass" to "pw",
        "backups" to "http://a2.tv", "favs" to setOf("1:7"), "p_1:7" to 60_000L, "d_1:7" to 600_000L, "t_1:7" to 5L, "lastId" to "9"))

    @Test fun `mise a jour puis autre fournisseur puis retour`() {
        Prefs.init(old())
        assertTrue(Prefs.isFav("1:7")); assertEquals(60_000L, Prefs.pos("1:7"))
        login("http://b.tv:80", "ub")
        assertTrue(Prefs.favs().isEmpty()); assertTrue(Prefs.resumeKeys().isEmpty()); assertEquals("", Prefs.lastLiveId)
        Prefs.toggleFav("1:8"); Prefs.savePos("1:7", 90_000, 600_000)
        login("http://a.tv:80", "ua")
        assertEquals(setOf("1:7"), Prefs.favs()); assertEquals(60_000L, Prefs.pos("1:7")); assertEquals("9", Prefs.lastLiveId)
        login("http://b.tv:80", "ub")
        assertEquals(setOf("1:8"), Prefs.favs()); assertEquals(90_000L, Prefs.pos("1:7"))
        Prefs.clearPos("1:7"); assertTrue(Prefs.resumeKeys().isEmpty())
    }

    @Test fun `meme compte malgre une nouvelle adresse ou de nouveaux codes`() {
        Prefs.init(old())
        login("http://a-nouveau.tv", "ua"); assertTrue(Prefs.isFav("1:7"))
        login("http://a-nouveau.tv", "renouvele"); assertTrue(Prefs.isFav("1:7"))
    }

    @Test fun `trois comptes separes et M3U a part`() {
        Prefs.init(Fake())
        login("http://a.tv", "ua"); Prefs.toggleFav("1:1")
        login("http://b.tv", "ub"); Prefs.toggleFav("1:2")
        Prefs.useM3u("http://a.tv/liste.m3u"); Prefs.mode = "m3u"
        assertTrue(Prefs.favs().isEmpty()); Prefs.toggleFav("1:3")
        login("http://a.tv", "ua"); assertEquals(setOf("1:1"), Prefs.favs())
        login("http://b.tv", "ub"); assertEquals(setOf("1:2"), Prefs.favs())
        Prefs.useM3u("http://a.tv/liste.m3u?v=2"); assertEquals(setOf("1:3"), Prefs.favs())
    }

    @Test fun `deconnexion sans trace des codes, liste retrouvee ensuite`() {
        val f = old(); Prefs.init(f); Prefs.logout()
        listOf("mode", "server", "user", "pass", "m3u", "origin", "announced", "backups").forEach { assertFalse(it, it in f.m) }
        assertFalse(f.m.values.any { it.toString().let { v -> "a.tv" in v || v == "ua" || v == "pw" } })
        Prefs.init(f)
        login("http://a.tv:80", "ua"); assertTrue(Prefs.isFav("1:7"))
    }

    @Test fun `theme Verre par defaut, remis a Mosaique seulement apres deux plantages rapproches`() {
        Prefs.init(Fake()); assertEquals(4, Prefs.theme)
        Prefs.onCrash(1_000_000_000L); assertEquals(4, Prefs.theme)
        Prefs.onCrash(1_000_700_000L); assertEquals(4, Prefs.theme)  // 11 min 40 après
        Prefs.onCrash(1_000_760_000L); assertEquals(0, Prefs.theme)
    }

    @Test fun `sauvegarde sans codes ni adresses ni autre compte`() {
        Prefs.init(old())
        listOf("mode", "server", "user", "pass", "m3u", "origin", "announced", "backups", "scope", "a_1f", "@1/favs").forEach {
            assertNull(it, Prefs.backupName(it)); assertNull(it, Prefs.restoreKey(it))
        }
        listOf("favs", "p_1:7", "m_3:4", "theme", "sort").forEach { assertEquals(it, Prefs.backupName(it)); assertEquals(it, Prefs.restoreKey(it)) }
        login("http://b.tv", "ub")
        assertNull(Prefs.backupName("favs"))  // Ma liste de A
        assertEquals("favs", Prefs.backupName("@1/favs")); assertEquals("@1/favs", Prefs.restoreKey("favs"))
        assertEquals("theme", Prefs.restoreKey("theme"))
    }
}
