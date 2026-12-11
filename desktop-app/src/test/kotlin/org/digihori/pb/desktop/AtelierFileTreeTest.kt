package org.digihori.pb.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class AtelierFileTreeTest {
    @Test fun expandingDirectoriesRevealsNestedBasicFiles() {
        val root = Files.createTempDirectory("atelier-file-tree")
        try {
            val folder = Files.createDirectory(root.resolve("programs"))
            val nested = Files.createDirectory(folder.resolve("samples"))
            val basic = Files.writeString(nested.resolve("test.bas"), "10 END")
            Files.writeString(nested.resolve("notes.txt"), "Notes")
            assertEquals(listOf(folder), treeEntries(root, emptySet()).map { it.path })
            val openFolder = toggleExpandedFolder(emptySet(), folder)
            assertEquals(setOf(folder), openFolder)
            assertEquals(listOf(folder, nested), treeEntries(root, openFolder).map { it.path })
            val openNested = toggleExpandedFolder(openFolder, nested)
            val expanded = treeEntries(root, openNested)
            assertEquals(listOf(folder, nested, basic), expanded.map { it.path })
            assertEquals(listOf(0, 1, 2), expanded.map { it.depth })
            assertEquals(listOf(folder), treeEntries(root, toggleExpandedFolder(openNested, folder)).map { it.path })
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
