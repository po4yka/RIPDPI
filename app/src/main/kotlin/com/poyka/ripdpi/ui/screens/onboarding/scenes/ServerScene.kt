@file:Suppress("MagicNumber")

package com.poyka.ripdpi.ui.screens.onboarding.scenes

import kotlin.math.sin

private const val PhoneX = 40f
private const val RackX = 156f
private const val RackW = 48f
private const val RackTop = 60f
private const val SocketY = 112f
private const val GlobeX = 262f
private const val GlobeY = Ground - 28f
private const val PlugAway = 116f
private const val PlugOn = 1.2f
private const val PlugOff = 6.8f
private const val Units = 4

internal class ServerScene(
    parts: Parts,
) : Scene(parts) {
    private val loop = Loop(9f)
    private val plug = Spring(PlugAway)
    private val arrive = Spring()
    private val badge = Spring()
    private var linked = 0f
    private var packet = 0f

    override val stillAt = 5f

    override fun enter(frame: Frame) {
        super.enter(frame)
        loop.reset()
        linked = 0f
        packet = 0f
        plug.x = PlugAway
        listOf(arrive, badge).forEach { it.x = 0f }
        listOf(plug, arrive, badge).forEach { it.v = 0f }
    }

    override fun Pen.draw(frame: Frame) {
        val dt = frame.dt
        loop.step(since)
        val on = frame.server || (loop.at >= PlugOn && loop.at < PlugOff)
        plug.step(if (on) RackX else PlugAway, 70f, 13f, dt)
        val was = linked
        linked = cl(linked + if (on && plug.x > RackX - 2f) dt * 1.4f else -dt * 3f)
        if (was == 0f && linked > 0f) {
            parts.ring(RackX, SocketY, colors.signal, 6f)
            parts.dust(RackX, SocketY, colors.signal)
        }
        arrive.step(0f, 160f, 9f, dt)
        badge.step(if (frame.server) 1f else 0f, 140f, 12f, dt)
        sky(0.7f)
        rise(4f) { globe(GlobeX, GlobeY, 14f, arrive.x, 0.3f + linked * 0.7f) }
        rise(0f) {
            shadow(PhoneX, Ground + 1f, 15f)
            phone(PhoneX, Ground, 26f, 48f, 0f, colors.night)
            circ(PhoneX, Ground - 26f, 4f)
            stroke(colors.glowHigh, 0.35f + linked * 0.65f, 1.4f)
            fill(colors.signal, linked)
        }
        packets(dt)
        rise(2f) { rack() }
        cable()
        carrier(on)
    }

    private fun Pen.rack() {
        shadow(RackX + RackW / 2f, Ground + 1f, RackW * 0.62f)
        rr(RackX, RackTop, RackW, Ground - RackTop - 3f, 5f)
        fill(colors.paper)
        fill(colors.ink, 0.12f)
        stroke(colors.ink, 1f, 1.8f)
        listOf(RackX + 5f, RackX + RackW - 11f).forEach { x ->
            rr(x, Ground - 4f, 6f, 4f, 1.5f)
            fill(colors.ink)
        }
        repeat(Units) { i ->
            val y = RackTop + 6f + i * 17f
            rr(RackX + 6f, y, RackW - 12f, 13f, 2.5f)
            fill(colors.night)
            val lit = cl(linked * Units - i)
            val blink = 0.7f + 0.3f * sin(time * (5f + i) + i * 2f)
            repeat(2) { k ->
                circ(RackX + 12f + k * 6f, y + 6.5f, 1.7f)
                fill(colors.tone(0.35f))
                fill(colors.glow, lit * if (k == 0) 1f else blink)
            }
            repeat(3) { k ->
                val x = RackX + 26f + k * 5f
                seg(x, y + 4f, x, y + 9f, colors.nightLight, 0.4f, 1.3f)
            }
        }
        if (badge.x > 0.02f) {
            at(RackX + RackW, RackTop, sx = badge.x, sy = badge.x) {
                circ(0f, 0f, 9f)
                fill(colors.signal)
                stroke(colors.ink, 1f, 1.6f)
                shape {
                    moveTo(-3.8f, 0.2f)
                    lineTo(-1f, 3f)
                    lineTo(4f, -2.8f)
                }
                stroke(colors.paper, 1f, 2f)
            }
        }
    }

    private fun Pen.cable() {
        val tension = cl((plug.x - PlugAway) / (RackX - PlugAway))
        val startX = PhoneX + 13f
        val startY = Ground - 14f
        repeat(2) { pass ->
            shape {
                moveTo(startX, startY)
                cubicTo(startX + 26f, Ground + 6f - tension * 4f, plug.x - 44f, Ground + 8f, plug.x - 9f, SocketY)
            }
            if (pass == 0) {
                stroke(colors.ink, 0.95f, 2.4f)
            } else {
                stroke(colors.glow, linked, 1.2f, dash = 3f, gap = 5f, phase = -time * 22f)
            }
        }
        repeat(2) { k ->
            seg(plug.x - 1f, SocketY - 2f + k * 4f, plug.x + 3f, SocketY - 2f + k * 4f, colors.ink, 1f, 1.5f)
        }
        rr(plug.x - 10f, SocketY - 5f, 9f, 10f, 2.5f)
        fill(colors.ink)
        fill(colors.signal, linked)
    }

    private fun Pen.carrier(on: Boolean) {
        val x = plug.x - 21f
        shadow(x, Ground + 2f, 10f)
        ghost(
            Ghost(
                x = x,
                y = Ground - 11f,
                s = 1.05f,
                lag = plug.v / 90f,
                look = 1f,
                lookY = if (linked > 0.5f) -0.5f else 0f,
                eye = if (on && linked < 0.2f) Eye.Narrow else Eye.Open,
                id = 5,
            ),
        )
    }

    private fun Pen.packets(dt: Float) {
        if (linked <= 0f) {
            packet = 0f
            return
        }
        val from = RackX + RackW
        val to = GlobeX - 16f
        val end = mix(from, to, ease(linked))
        shape {
            moveTo(from, GlobeY)
            lineTo(end, GlobeY)
        }
        stroke(colors.signal, 0.2f, 6f)
        stroke(colors.signal, 0.9f, 1.4f, dash = 3f, gap = 4f, phase = -time * 18f)
        if (linked < 1f) return
        val was = packet
        packet = fract(packet + dt * 0.8f)
        if (packet < was) arrive.v += 3f
        star(mix(from, to, packet), GlobeY, 4f, time * 3f)
        fill(colors.signal)
    }
}
