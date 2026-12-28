package io.theficos.usuals.data.local

/** Shared byte boundary for legacy and current portable shopping formats. */
object ShoppingArchiveContract {
    const val MAX_BYTES = 32 * 1024 * 1024
    fun checkSize(text: String) { if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) throw ShoppingArchiveFailure(ArchiveProblem.SIZE) }
}
enum class ArchiveProblem { SIZE, VERSION, INVALID, READ, WRITE, RECOVERY }
class ShoppingArchiveFailure(val problem: ArchiveProblem) : IllegalArgumentException(problem.name)
data class ArchiveListPreview(val name: String, val copy: Boolean, val items: Int, val shops: Int, val purchases: Int, val skipped: Int, val existing: Boolean = false, val destinationName: String = name)
data class ShoppingArchivePreview(val lists: List<ArchiveListPreview>, val receipts: Int = 0, val agedOut: Int = 0) {
    val skipped get() = lists.sumOf { it.skipped }
}

data class ArchiveDestination(val existing: ListEntity?, val copyRequired: Boolean)

/** A locally restored list may later be uploaded with archiveSource == id. It cannot be its own account copy. */
fun List<ListEntity>.archiveDestination(source: String, shared: Boolean): ArchiveDestination {
    val original = firstOrNull { it.id == source }
    val copy = shared || original?.synced == true
    val existing = if (copy) firstOrNull { it.id != source && it.archiveSource == source } else original
    return ArchiveDestination(existing, copy)
}
