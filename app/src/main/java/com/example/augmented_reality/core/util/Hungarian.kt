package com.example.augmented_reality.core.util

/**
 * 최소 비용 배정. 비용이 [rejectAbove] 이상인 쌍은 배정하지 않는다.
 * 행 수와 열 수가 달라도 동작하며, 결과는 각 행의 열 인덱스 또는 -1이다.
 */
object Hungarian {
    fun assign(cost: Array<DoubleArray>, rejectAbove: Double): IntArray {
        val rows = cost.size
        if (rows == 0) return IntArray(0)
        val cols = cost[0].size
        if (cols == 0) return IntArray(rows) { -1 }

        val size = maxOf(rows, cols)
        val matrix = Array(size + 1) { DoubleArray(size + 1) }
        for (row in 1..size) {
            for (col in 1..size) {
                matrix[row][col] = when {
                    row <= rows && col <= cols -> cost[row - 1][col - 1]
                    else -> rejectAbove
                }
            }
        }

        val potentialRow = DoubleArray(size + 1)
        val potentialCol = DoubleArray(size + 1)
        val assignment = IntArray(size + 1)
        val path = IntArray(size + 1)

        for (row in 1..size) {
            assignment[0] = row
            var currentCol = 0
            val minimum = DoubleArray(size + 1) { Double.POSITIVE_INFINITY }
            val used = BooleanArray(size + 1)
            do {
                used[currentCol] = true
                val currentRow = assignment[currentCol]
                var delta = Double.POSITIVE_INFINITY
                var nextCol = 0
                for (col in 1..size) {
                    if (used[col]) continue
                    val reduced = matrix[currentRow][col] - potentialRow[currentRow] - potentialCol[col]
                    if (reduced < minimum[col]) {
                        minimum[col] = reduced
                        path[col] = currentCol
                    }
                    if (minimum[col] < delta) {
                        delta = minimum[col]
                        nextCol = col
                    }
                }
                for (col in 0..size) {
                    if (used[col]) {
                        potentialRow[assignment[col]] += delta
                        potentialCol[col] -= delta
                    } else {
                        minimum[col] -= delta
                    }
                }
                currentCol = nextCol
            } while (assignment[currentCol] != 0)
            do {
                val previous = path[currentCol]
                assignment[currentCol] = assignment[previous]
                currentCol = previous
            } while (currentCol != 0)
        }

        val result = IntArray(rows) { -1 }
        val columnOfRow = IntArray(size + 1)
        for (col in 1..size) {
            val row = assignment[col]
            if (row in 1..size) columnOfRow[row] = col
        }
        for (row in 1..rows) {
            val col = columnOfRow[row]
            if (col in 1..cols && cost[row - 1][col - 1] < rejectAbove) {
                result[row - 1] = col - 1
            }
        }
        return result
    }
}
