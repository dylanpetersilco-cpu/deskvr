package com.deskvr.core

import com.deskvr.core.os.AppLibrary
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.FileKind
import com.deskvr.core.os.SiteIcon
import com.deskvr.core.os.look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteIconTest {
    @Test fun findsTheBigIconsOfAPage() {
        val html = """<head><link rel="icon" href="/fav32.png" sizes="32x32"><link rel=icon sizes=192x192 href=/fav192.png>
            <LINK REL='apple-touch-icon' SIZES='180x180' HREF='https://cdn.site.com/a.png?x=1&amp;y=2'><link rel="stylesheet" href="/s.css">
            <link rel="icon" href="logo.svg" sizes="any"><link rel="apple-touch-icon" href="http://plain.com/b.png">"""
        assertEquals(listOf("https://cdn.site.com/a.png?x=1&y=2", "https://site.com/fav192.png"), SiteIcon.inPage(html, "https://site.com/app/"))
    }

    @Test fun usualPlaceIsAtTheTopOfTheSiteAndOnlyOverHttps() {
        assertEquals(listOf("https://docs.google.com/apple-touch-icon.png"), SiteIcon.usual("https://docs.google.com/presentation/u/0/"))
        assertTrue(SiteIcon.usual("http://site.com/").isEmpty())
        assertTrue(SiteIcon.usual("not an address").isEmpty())
    }

    @Test fun everySiteHasItsOwnFile() {
        val names = AppLibrary.WEBSITES.map { SiteIcon.fileName(it.target) }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.none { '/' in it })
    }

    @Test fun platesAreLitFromAbove() {
        for (a in AppLibrary.TOOLS + AppLibrary.WEBSITES) {
            val (top, bottom) = AppLibrary.plate(a)
            fun sum(c: Long) = ((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)
            assertTrue(a.label, sum(top) > sum(bottom))
            assertEquals(0xFFL, top shr 24); assertEquals(0xFFL, bottom shr 24)
        }
    }

    @Test fun knownFoldersLookLikeWhatIsInThem() {
        assertEquals(FileKind.PHOTO, FileItem("Pictures", "Pictures", FileKind.FOLDER, onPc = true).look())
        assertEquals(FileKind.FOLDER, FileItem("Homework", "x", FileKind.FOLDER, onPc = true).look())
    }
}
