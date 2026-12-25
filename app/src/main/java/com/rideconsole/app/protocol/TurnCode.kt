package com.rideconsole.app.protocol

/** Turn arrows the console knows (PROTOCOL.md section 4). [code] is sent as a raw byte. */
enum class TurnCode(val code: Int, val label: String) {
    LEFT(1, "Turn left"),
    SHARP_LEFT(2, "Sharp left"),
    SLIGHT_LEFT(3, "Slight left"),
    RIGHT(4, "Turn right"),
    SHARP_RIGHT(5, "Sharp right"),
    SLIGHT_RIGHT(6, "Slight right"),
    U_TURN_LEFT(7, "U-turn to the left"),
    STRAIGHT(8, "Straight"),
    DESTINATION(9, "Destination"),
    HEAD_SOUTH_EAST(15, "Head south-east"),
    HEAD_SOUTH(16, "Head south"),
    HEAD_SOUTH_WEST(17, "Head south-west"),
    HEAD_WEST(18, "Head west"),
    HEAD_NORTH_WEST(19, "Head north-west"),
    ROUNDABOUT_SHARP_LEFT(20, "Roundabout, sharp left"),
    ROUNDABOUT_LEFT(21, "Roundabout, left"),
    ROUNDABOUT_SLIGHT_LEFT(22, "Roundabout, slight left"),
    ROUNDABOUT_STRAIGHT(23, "Roundabout, straight"),
    ROUNDABOUT_SLIGHT_RIGHT(24, "Roundabout, slight right"),
    ROUNDABOUT_RIGHT(25, "Roundabout, right"),
    ROUNDABOUT_SHARP_RIGHT(26, "Roundabout, sharp right"),
    FORK_LEFT(31, "Fork left"),
    FORK_RIGHT(32, "Fork right"),
    U_TURN_RIGHT(39, "U-turn to the right"),
    HEAD_NORTH(40, "Head north"),
    HEAD_NORTH_EAST(41, "Head north-east"),
    HEAD_EAST(42, "Head east"),
    FERRY(43, "Ferry"),

    /** Sent instead of the real turn when guidance is unavailable (PROTOCOL.md section 3). */
    NO_GUIDANCE(46, "No guidance"),
}

/** Navigation status, byte 23 (PROTOCOL.md section 3). */
enum class NavStatus(val code: Char, val hidesTurn: Boolean = false) {
    NO_SIGNAL('0', hidesTurn = true),
    NORMAL('1'),
    REROUTING('2', hidesTurn = true),
    WAYPOINT('3'),
    GPS_LOST('4', hidesTurn = true),
    ARRIVED('5'),
    NO_INTERNET('6', hidesTurn = true),
}
