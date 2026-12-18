// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

object LibrarySort {
    const val NAME = "name"
    const val DATE = "date"

    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val da = a.substring(i, ei).trimStart('0')
                val db = b.substring(j, ej).trimStart('0')
                if (da.length != db.length) return da.length - db.length
                val cmp = da.compareTo(db)
                if (cmp != 0) return cmp
                i = ei
                j = ej
            } else {
                val la = ca.lowercaseChar()
                val lb = cb.lowercaseChar()
                if (la != lb) return la.compareTo(lb)
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    fun <T> sort(items: List<T>, field: String, descending: Boolean, name: (T) -> String, modified: (T) -> Long): List<T> {
        if (field == DATE) {
            val dated = items.map { it to modified(it) }
            val known = dated.filter { it.second > 0L }
            val unknown = dated.filter { it.second <= 0L }
            val byName = Comparator<Pair<T, Long>> { x, y -> naturalCompare(name(x.first), name(y.first)) }
            val byDate = if (descending) compareByDescending<Pair<T, Long>> { it.second } else compareBy { it.second }
            return known.sortedWith(byDate.then(byName)).map { it.first } +
                unknown.sortedWith(byName).map { it.first }
        }
        val byName = Comparator<T> { x, y -> naturalCompare(name(x), name(y)) }
        return items.sortedWith(if (descending) byName.reversed() else byName)
    }
}
