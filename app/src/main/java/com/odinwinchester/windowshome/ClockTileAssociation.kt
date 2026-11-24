package com.odinwinchester.windowshome

private val clockPackages = setOf(
    "com.android.deskclock",
    "com.google.android.deskclock",
    "com.miui.clock",
    "com.sec.android.app.clockpackage"
)

/** Keep the original app target and saved layout while choosing the clock presenter. */
internal fun associateClockTile(tile: Tile): Tile {
    val packageName = tile.app?.substringAfter('|', "")?.substringBefore('/')
    return if (tile.kind == Kind.APP && packageName in clockPackages) tile.copy(kind = Kind.CLOCK) else tile
}
