package example

/** Whether a database error means the database went away, rather than the statement failing. */
fun isOutage(sqlState: String): Boolean = sqlState.length == 5 && sqlState in WENT_AWAY

// Declared after the function on purpose: its mutants come after the function's in a batch, so the
// file's class is already initialised, under the function's mutant, when they are switched on.
private val WENT_AWAY = setOf("57P01", "57P02")
