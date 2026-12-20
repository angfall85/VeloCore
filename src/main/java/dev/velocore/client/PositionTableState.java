package dev.velocore.client;

/** Allows the development harness to check application and release without retaining the table. */
public interface PositionTableState {
    boolean velocore$hasPositionTable();
}
