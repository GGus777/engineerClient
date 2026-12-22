package com.engineerclient.roomeditor

// A waypoint type of the player's own. Waypoints hold its name and their own look, so a shared pack needs no list of types. Field names = saved.
data class CustomType(val name: String, val rgba: Int, val filled: Boolean, val numbered: Boolean)
