package com.nuvio.app.features.streams

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.badge_anton
import nuvio.composeapp.generated.resources.badge_archivo_bold
import nuvio.composeapp.generated.resources.badge_archivo_extrabold
import nuvio.composeapp.generated.resources.badge_barlowcondensed_bold
import nuvio.composeapp.generated.resources.badge_dmsans_black
import nuvio.composeapp.generated.resources.badge_inter_extrabold
import nuvio.composeapp.generated.resources.badge_inter_semibold
import nuvio.composeapp.generated.resources.badge_montserrat_black
import nuvio.composeapp.generated.resources.badge_oswald_bold
import nuvio.composeapp.generated.resources.badge_pt_serif_web_bold
import nuvio.composeapp.generated.resources.badge_roboto_bold
import nuvio.composeapp.generated.resources.badge_roboto_condensed_medium
import nuvio.composeapp.generated.resources.badge_roboto_extrabold
import nuvio.composeapp.generated.resources.badge_roboto_semibold
import nuvio.composeapp.generated.resources.badge_rubik_medium
import nuvio.composeapp.generated.resources.badge_rubik_semibold
import nuvio.composeapp.generated.resources.badge_teko_bold
import nuvio.composeapp.generated.resources.badge_unbounded_bold
import org.jetbrains.compose.resources.Font

/** The badge template fonts bundled as composeResources/font/badge_<name>.ttf (the native player exports them too). */
internal val BADGE_TEMPLATE_FONTS = listOf(
    "anton", "archivo_bold", "archivo_extrabold", "barlowcondensed_bold", "dmsans_black", "inter_extrabold",
    "inter_semibold", "montserrat_black", "oswald_bold", "pt_serif_web_bold", "roboto_bold", "roboto_condensed_medium",
    "roboto_extrabold", "roboto_semibold", "rubik_medium", "rubik_semibold", "teko_bold", "unbounded_bold",
)

/** The bundled font a badge template names (see BadgeTemplates); null for an unknown name, which keeps the default font. */
@Composable
internal fun badgeTemplateFontFamily(name: String): FontFamily? = when (name) {
    "anton" -> FontFamily(Font(Res.font.badge_anton))
    "archivo_bold" -> FontFamily(Font(Res.font.badge_archivo_bold))
    "archivo_extrabold" -> FontFamily(Font(Res.font.badge_archivo_extrabold))
    "barlowcondensed_bold" -> FontFamily(Font(Res.font.badge_barlowcondensed_bold))
    "dmsans_black" -> FontFamily(Font(Res.font.badge_dmsans_black))
    "inter_extrabold" -> FontFamily(Font(Res.font.badge_inter_extrabold))
    "inter_semibold" -> FontFamily(Font(Res.font.badge_inter_semibold))
    "montserrat_black" -> FontFamily(Font(Res.font.badge_montserrat_black))
    "oswald_bold" -> FontFamily(Font(Res.font.badge_oswald_bold))
    "pt_serif_web_bold" -> FontFamily(Font(Res.font.badge_pt_serif_web_bold))
    "roboto_bold" -> FontFamily(Font(Res.font.badge_roboto_bold))
    "roboto_condensed_medium" -> FontFamily(Font(Res.font.badge_roboto_condensed_medium))
    "roboto_extrabold" -> FontFamily(Font(Res.font.badge_roboto_extrabold))
    "roboto_semibold" -> FontFamily(Font(Res.font.badge_roboto_semibold))
    "rubik_medium" -> FontFamily(Font(Res.font.badge_rubik_medium))
    "rubik_semibold" -> FontFamily(Font(Res.font.badge_rubik_semibold))
    "teko_bold" -> FontFamily(Font(Res.font.badge_teko_bold))
    "unbounded_bold" -> FontFamily(Font(Res.font.badge_unbounded_bold))
    else -> null
}
