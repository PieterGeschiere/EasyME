package dev.easyme.db;

/**
 * Thrown when a database read that gates an item-moving operation fails.
 * Callers must abort the operation (leaving the player's items untouched) instead of
 * treating the failure as "no data".
 */
public final class DatabaseException extends RuntimeException {
    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }
}
