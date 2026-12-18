package com.streamflixreborn.streamflix.kids

internal enum class KidHistoryRow(val label: String, internal val preferencePrefix: String) {
    CONTINUE_WATCHING("Continue Watching", "continue/"),
    WATCH_AGAIN("Watch Again", "again/")
}

/** Presentation-only overrides. The persistence callbacks never access watch history. */
internal class KidHistoryDismissals(
    private val read: () -> Map<String, *>,
    private val write: (preferenceKey: String, title: String?) -> Unit
) {
    fun dismiss(row: KidHistoryRow, key: String, title: String) {
        write(row.preferencePrefix + key, title)
    }

    fun restore(row: KidHistoryRow, key: String) {
        write(row.preferencePrefix + key, null)
    }

    fun dismissed(row: KidHistoryRow): Map<String, String> = dismissed(row, read())

    private fun dismissed(row: KidHistoryRow, saved: Map<String, *>): Map<String, String> = saved.entries
        .asSequence()
        .filter { it.key.startsWith(row.preferencePrefix) && it.value is String }
        .map { it.key.removePrefix(row.preferencePrefix) to (it.value as String) }
        .sortedWith(compareBy<Pair<String, String>, String>(String.CASE_INSENSITIVE_ORDER) { it.second }.thenBy { it.first })
        .toMap()

    fun <T> visible(row: KidHistoryRow, orderedTitles: List<T>, key: (T) -> String): List<T> {
        val hidden = dismissed(row)
        return orderedTitles.filterNot { key(it) in hidden }
    }

    fun rowsFor(key: String, membership: Map<KidHistoryRow, Set<String>>): Set<KidHistoryRow> {
        val saved = read()
        return KidHistoryRow.entries.filterTo(linkedSetOf()) { row ->
            key in membership[row].orEmpty() && saved[row.preferencePrefix + key] !is String
        }
    }
}
