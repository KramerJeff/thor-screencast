package com.thorcast.protocol

fun topScreenSize(physicalWidth: Int, physicalHeight: Int, rotation: Int): VideoSize =
    if (rotation == 1 || rotation == 3) VideoSize(physicalHeight, physicalWidth) else VideoSize(physicalWidth, physicalHeight)
