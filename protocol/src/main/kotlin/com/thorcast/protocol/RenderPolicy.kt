package com.thorcast.protocol

class RenderPolicy {
    fun shouldRender(newerOutputReady: Boolean): Boolean = !newerOutputReady
}
