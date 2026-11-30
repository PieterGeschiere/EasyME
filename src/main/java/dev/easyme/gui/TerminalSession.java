package dev.easyme.gui;

import dev.easyme.model.SortMode;
import dev.easyme.network.NetworkManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TerminalSession {
    public final UUID playerUuid;
    public final UUID networkId;
    public String searchQuery;      // null or empty = unfiltered
    public SortMode sortMode;       // QUANTITY_DESC (default), ALPHABETICAL_ASC, ITEM_TYPE
    public int rowOffset;           // 0-based row index (1 row = 9 items)
    public boolean awaitingSearch;  // prevents cleanup while Dialog is open

    public int maxRowOffset;
    public final List<NetworkManager.AggregatedItem> visibleEntries = new ArrayList<>();

    public TerminalSession(UUID playerUuid, UUID networkId) {
        this.playerUuid = playerUuid;
        this.networkId = networkId;
        this.searchQuery = null;
        this.sortMode = SortMode.QUANTITY_DESC;
        this.rowOffset = 0;
        this.awaitingSearch = false;
        this.maxRowOffset = 0;
    }

    public boolean hasSearchFilter() {
        return searchQuery != null && !searchQuery.isEmpty();
    }
}
