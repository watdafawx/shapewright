package io.github.watdafawx.shapewright.screen;

/**
 * How the themed rooms screen shares its left column: the list on top, then under it what must always be readable (the
 * warnings, then the size lines) and the description of the room, which takes what is left and is the only thing that
 * may be cut. Plain numbers, so every window size can be tested.
 */
final class RoomTextLayout {

    /** Space between the list and the text under it, and the height of one line of text. */
    static final int GAP = 8, LINE = 10;
    /** Space kept free above the switches below the text. */
    static final int BOTTOM = 4;

    private RoomTextLayout() {}

    /**
     * The list's height. It leaves the text its wanted space ({@code reserved}); where the window is too small for that
     * it gives way, down to three rows and then to nothing, so that {@code fixed} (the gap, the warnings and the size
     * lines) and one line of the description (with its ellipsis) still fit under it.
     *
     * @param content  height of the whole list
     * @param area     height from the list's top to the switches below the text
     * @param row      height of a row
     * @param reserved what the text would like under the list
     * @param fixed    what must fit under the list whatever the window
     */
    static int listHeight(int content, int area, int row, int reserved, int fixed) {
        int wanted = area - reserved;
        int floor = Math.max(0, Math.min(3 * row, area - BOTTOM - fixed - LINE));
        return Math.min(content, Math.max(0, Math.max(floor, wanted)));
    }

    /** How many lines of the description fit under the fixed text (0 when none does). */
    static int aboutLines(int area, int listH, int fixed) {
        return Math.max(0, (area - listH - fixed) / LINE);
    }
}
