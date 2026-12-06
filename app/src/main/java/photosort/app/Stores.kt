package photosort.app

import photosort.core.Category
import photosort.core.ClipEmbedder
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Image embeddings kept between runs, keyed by MediaStore id. An entry is
 * reused only while the file's size and modification time are unchanged.
 */
class EmbeddingStore(private val file: File) {
    data class Entry(val size: Long, val modified: Long, val embedding: FloatArray)

    private val entries = HashMap<Long, Entry>()

    @Synchronized
    fun load() {
        entries.clear()
        if (!file.isFile) return
        runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                check(input.readInt() == VERSION)
                repeat(input.readInt()) {
                    val id = input.readLong()
                    val size = input.readLong()
                    val modified = input.readLong()
                    val v = FloatArray(ClipEmbedder.DIM) { input.readFloat() }
                    entries[id] = Entry(size, modified, v)
                }
            }
        }.onFailure { entries.clear() }
    }

    @Synchronized
    fun get(id: Long, size: Long?, modified: Long?): FloatArray? =
        entries[id]?.takeIf { it.size == (size ?: 0) && it.modified == (modified ?: 0) }?.embedding

    @Synchronized
    fun put(id: Long, size: Long?, modified: Long?, embedding: FloatArray) {
        entries[id] = Entry(size ?: 0, modified ?: 0, embedding)
    }

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun save() {
        val tmp = File(file.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(VERSION)
            out.writeInt(entries.size)
            for ((id, e) in entries) {
                out.writeLong(id)
                out.writeLong(e.size)
                out.writeLong(e.modified)
                e.embedding.forEach(out::writeFloat)
            }
        }
        tmp.renameTo(file)
    }

    private companion object {
        const val VERSION = 1
    }
}

/** Categories the user set by hand, one `id<TAB>CATEGORY` per line. */
class LabelStore(private val file: File) {
    private val labels = HashMap<Long, Category>()

    @Synchronized
    fun load() {
        labels.clear()
        if (!file.isFile) return
        file.readLines().forEach { line ->
            val parts = line.split('\t')
            val id = parts.getOrNull(0)?.toLongOrNull()
            val category = parts.getOrNull(1)?.let { runCatching { Category.valueOf(it) }.getOrNull() }
            if (id != null && category != null) labels[id] = category
        }
    }

    @Synchronized
    fun all(): Map<Long, Category> = HashMap(labels)

    @Synchronized
    fun set(id: Long, category: Category?) = setAll(listOf(id), category)

    @Synchronized
    fun setAll(ids: Collection<Long>, category: Category?) {
        for (id in ids) if (category == null) labels.remove(id) else labels[id] = category
        file.writeText(labels.entries.joinToString("") { "${it.key}\t${it.value.name}\n" })
    }
}
