package io.github.jackwener.dsh.core.platform

import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * File-tree size and deletion that never follow symbolic links.
 *
 * `File.deleteRecursively()` and `FileTreeWalk` follow `isDirectory` on a symlink: a link inside a
 * cache folder pointing at another app's (or our own) directory could otherwise cause cleanup to
 * measure or delete files outside the tree it was given. `walkFileTree` without FOLLOW_LINKS visits
 * a symlink only as a link and deletes the link itself.
 */
object NoFollowFiles {
    fun sizeBytes(root: java.io.File?): Long {
        if (root == null || !Files.exists(root.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return 0L
        val path = root.toPath()
        if (!Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return sizeOfFile(path)
        var total = 0L
        runCatching {
            Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    total += if (attrs.isSymbolicLink) 0L else attrs.size()
                    return FileVisitResult.CONTINUE
                }
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink) return FileVisitResult.SKIP_SUBTREE
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult = FileVisitResult.CONTINUE
            })
        }
        return total
    }

    /** Deletes [root] (or a single file / link) and returns the regular-file bytes removed. Never throws. */
    fun deleteTree(root: java.io.File?): Long {
        if (root == null || !Files.exists(root.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return 0L
        val path = root.toPath()
        if (!Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            val s = sizeOfFile(path)
            Files.deleteIfExists(path)
            return s
        }
        var freed = 0L
        runCatching {
            Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val s = if (attrs.isSymbolicLink) 0L else attrs.size()
                    runCatching { Files.deleteIfExists(file); freed += s }
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                    runCatching { Files.deleteIfExists(dir) }
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }
                    return FileVisitResult.CONTINUE
                }
            })
        }
        return freed
    }

    /** Deletes the *contents* of [dir] without following symlinks, leaving [dir] itself in place. */
    fun clearChildren(dir: java.io.File?): Long {
        val children = dir?.listFiles() ?: return 0L
        var freed = 0L
        children.forEach { child ->
            // Only touch non-symlink entries; a symlink entry itself is safe to unlink.
            freed += deleteTree(child)
        }
        return freed
    }

    private fun sizeOfFile(path: Path): Long =
        runCatching { val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS); if (attrs.isSymbolicLink) 0L else attrs.size() }.getOrDefault(0L)
}
