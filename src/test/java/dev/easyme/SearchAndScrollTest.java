package dev.easyme;

import dev.easyme.item.SearchIndex;
import dev.easyme.model.SortMode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchAndScrollTest {

    @Test
    void multiWordAndPrefixSearchMatchesCorrectly() {
        SearchIndex diamondPick = new SearchIndex(
                "diamond_pickaxe diamond pickaxe lucky miner soulbound fortune 3 efficiency 5",
                "fortune 3 efficiency 5",
                "soulbound ancient relic",
                "diamond_pickaxe diamond pickaxe",
                "Lucky Miner"
        );
        SearchIndex namedFortuneBook = new SearchIndex(
                "paper fortune cookie tasty snack",
                "",
                "tasty snack",
                "paper",
                "Fortune Cookie"
        );
        SearchIndex oakLog = new SearchIndex(
                "oak_log oak log",
                "",
                "",
                "oak_log oak log",
                "oak log"
        );

        // Multi-word AND matching
        assertTrue(diamondPick.matches("dia pick"));
        assertTrue(diamondPick.matches("lucky eff"));
        assertFalse(diamondPick.matches("dia sword"));

        // # prefix: enchantments only
        assertTrue(diamondPick.matches("#fortune"));
        assertFalse(namedFortuneBook.matches("#fortune"));
        assertTrue(namedFortuneBook.matches("fortune"));

        // $ prefix: lore only
        assertTrue(diamondPick.matches("$soulbound"));
        assertFalse(diamondPick.matches("$diamond"));
        assertTrue(namedFortuneBook.matches("$tasty"));

        // @ prefix: material only
        assertTrue(oakLog.matches("@log"));
        assertFalse(diamondPick.matches("@log"));
        assertTrue(diamondPick.matches("@pickaxe"));

        // Combined prefixes
        assertTrue(diamondPick.matches("@pickaxe #fortune $soulbound"));
        assertFalse(diamondPick.matches("@pickaxe #silk $soulbound"));
    }

    @Test
    void sortModeCyclesInSpecificationOrder() {
        assertEquals(SortMode.ALPHABETICAL_ASC, SortMode.QUANTITY_DESC.next());
        assertEquals(SortMode.ITEM_TYPE, SortMode.ALPHABETICAL_ASC.next());
        assertEquals(SortMode.QUANTITY_DESC, SortMode.ITEM_TYPE.next());
    }

    @Test
    void rowScrollingMathClampsCorrectly() {
        // 100 items -> 12 rows -> maxRowOffset = 7
        int n = 100;
        int totalRows = (int) Math.ceil(n / 9.0);
        int maxRowOffset = Math.max(0, totalRows - 5);
        assertEquals(12, totalRows);
        assertEquals(7, maxRowOffset);

        int rowOffset = Math.clamp(10, 0, maxRowOffset);
        assertEquals(7, rowOffset);
        assertEquals(63, rowOffset * 9);
        assertEquals(100, Math.min(n, rowOffset * 9 + 45));

        // 20 items -> 3 rows -> maxRowOffset = 0
        int smallRows = (int) Math.ceil(20 / 9.0);
        int smallMax = Math.max(0, smallRows - 5);
        assertEquals(3, smallRows);
        assertEquals(0, smallMax);
    }
}
