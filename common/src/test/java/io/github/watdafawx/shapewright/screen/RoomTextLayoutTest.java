package io.github.watdafawx.shapewright.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoomTextLayoutTest {

    private static final int ROW = 18, ABOUT = 112, LINE = RoomTextLayout.LINE;
    /** The fixed text of the screen: gap, the size and block count lines, the gap under them. */
    private static final int STATS = 2 * LINE + 5;

    private static int fixed(int warningsH) { return RoomTextLayout.GAP + warningsH + STATS; }

    @Test
    void withoutWarningsTheListIsAsBeforeAndWarningsMakeItShorter() {
        // The screen's smallest design size and a big one
        for (int area : new int[]{248, 400}) {
            int none = RoomTextLayout.listHeight(2000, area, ROW, ABOUT, fixed(0));
            assertEquals(Math.max(3 * ROW, area - ABOUT), none);
            int one = RoomTextLayout.listHeight(2000, area, ROW, ABOUT + 33, fixed(33));
            assertEquals(none - 33, one);
        }
    }

    @Test
    void theWarningsAlwaysFitAndOnlyTheDescriptionIsCut() {
        // every window from a tiny one to a huge one, with none to a lot of warning lines
        for (int area = 60; area <= 700; area += 7) {
            for (int warningLines = 0; warningLines <= 12; warningLines++) {
                int warningsH = warningLines == 0 ? 0 : warningLines * LINE + 3;
                int fixed = fixed(warningsH);
                int list = RoomTextLayout.listHeight(480, area, ROW, ABOUT + warningsH, fixed);
                assertTrue(list >= 0 && list <= 480, "list " + list);
                int about = RoomTextLayout.aboutLines(area - 4, list, fixed);
                assertTrue(about >= 0);
                // whenever the window can hold the fixed text at all, it is inside the area (the list gives way)
                if (area >= fixed + 4) {
                    assertTrue(list + fixed <= area, "warnings overflow: area " + area + ", list " + list + ", fixed " + fixed);
                    // and the description keeps a line (cut with an ellipsis) as long as the window has room for one
                    if (area >= fixed + LINE + 4) assertTrue(about >= 1, "no line for the description: area " + area + ", list " + list);
                    // the description gets only what the rest leaves, never space the warnings need
                    assertTrue(about == 0 || list + fixed + about * LINE <= area - 4, "description overflows");
                }
            }
        }
    }

    @Test
    void theListKeepsThreeRowsUntilTheWarningsNeedTheSpace() {
        int fixed = fixed(0);
        assertEquals(3 * ROW, RoomTextLayout.listHeight(480, 150, ROW, ABOUT, fixed));
        // 3 rows + the fixed text do not fit: the list gives way, the text stays, with a line of description
        int area = 3 * ROW + fixed + LINE + 4 - 20;
        int list = RoomTextLayout.listHeight(480, area, ROW, ABOUT, fixed);
        assertEquals(3 * ROW - 20, list);
        assertEquals(1, RoomTextLayout.aboutLines(area - 4, list, fixed));
    }

    @Test
    void aShortListIsNotStretched() {
        assertEquals(40, RoomTextLayout.listHeight(40, 400, ROW, ABOUT, fixed(0)));
    }
}
