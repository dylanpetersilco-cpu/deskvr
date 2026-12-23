package com.deskvr.core.os

/** [icon] a DeskVR glyph, [color] its plate (0xAARRGGBB). */
enum class FileKind(val icon: String, val color: Long) {
    FOLDER("folder", 0xFF2F6FE4L), PHOTO("photo", 0xFFC9632EL), VIDEO("film", 0xFF7A4FD6L), PDF("pdf", 0xFFC0392FL), MUSIC("music", 0xFFC23B78L), OTHER("file", 0xFF5A6A86L)
}

/** Something in Home's Files. [path] is a folder path or file address in [onPc]'s own form. */
data class FileItem(val name: String, val path: String, val kind: FileKind, val onPc: Boolean, val detail: String = "")

/** The folders everyone has look like what is in them. */
fun FileItem.look(): FileKind = if (kind != FileKind.FOLDER) kind else when (name) {
    "Photos", "Pictures", "Camera", "Screenshots" -> FileKind.PHOTO
    "Videos", "Movies" -> FileKind.VIDEO
    "Music" -> FileKind.MUSIC
    else -> FileKind.FOLDER
}

/** Naming, kinds and order of files. Pure logic, tested in FilesTest. */
object Files {
    private val PHOTO = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp")
    private val MUSIC = setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus")

    fun kindOf(name: String, folder: Boolean = false): FileKind = if (folder) FileKind.FOLDER else when (name.substringAfterLast('.', "").lowercase()) {
        in PHOTO -> FileKind.PHOTO
        in VIDEO -> FileKind.VIDEO
        in MUSIC -> FileKind.MUSIC
        "pdf" -> FileKind.PDF
        else -> FileKind.OTHER
    }

    /** Folders first, then by name with numbers in counting order ("part 2" before "part 10"). */
    fun sorted(items: List<FileItem>): List<FileItem> = items.sortedWith { a, b ->
        val f = (a.kind != FileKind.FOLDER).compareTo(b.kind != FileKind.FOLDER)
        if (f != 0) f else natural(a.name.lowercase(), b.name.lowercase())
    }

    fun natural(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val si = i; val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0'); val nb = b.substring(sj, j).trimStart('0')
                val c = if (na.length != nb.length) na.length.compareTo(nb.length) else na.compareTo(nb)
                if (c != 0) return c
            } else {
                val c = a[i].compareTo(b[j])
                if (c != 0) return c
                i++; j++
            }
        }
        return (a.length - i).compareTo(b.length - j)
    }

    /** Files DeskVR shows on a screen of its own: "photo:" or "video:" and the phone's address for it. */
    fun mediaSource(item: FileItem): String? = when (item.kind) {
        FileKind.PHOTO -> "photo:${item.path}"
        FileKind.VIDEO, FileKind.MUSIC -> "video:${item.path}"
        else -> null
    }

    /** The photos and videos next to [item] in [folder], for swiping through, and where [item] is in them. */
    fun album(folder: List<FileItem>, item: FileItem): Pair<List<FileItem>, Int> {
        val list = folder.filter { it.onPc == item.onPc && mediaSource(it) != null }
        val at = list.indexOf(item)
        return if (at < 0) listOf(item) to 0 else list to at
    }
}
