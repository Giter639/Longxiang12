package com.focusdu.app.vision

/**
 * X47「在场」口径（纯函数，单测锚定）。
 *
 * 融合状态机以 atDesk=false 判 AWAY，样本字段 atDesk 同口径：
 * 人在工位（人脸/身体/人物任一可见，或仍在离脸宽限期内）且久坐监测没有判定离座。
 *
 * X00 起引擎把 `sittingAway || !atDesk` 喂给状态机——正好是本函数的反面，
 * 真机上因此「在位被判离开、离座反而不判」；单测只覆盖状态机本身，接线错误一直没暴露。
 */
object Presence {
    fun resolve(atDesk: Boolean, sittingAway: Boolean): Boolean = atDesk && !sittingAway
}
