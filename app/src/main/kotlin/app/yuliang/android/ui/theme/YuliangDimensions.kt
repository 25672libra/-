package app.yuliang.android.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 集中式间距 Token */
@Immutable
data class YuliangSpacing(
    val xxs: Dp = 4.dp,
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 20.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val screenHorizontal: Dp = 20.dp,
    val cardPadding: Dp = 18.dp,
    val sectionGap: Dp = 16.dp,
    val hairline: Dp = 1.dp,
    val listBottomPaddingForFab: Dp = 88.dp,
)

/** 集中式圆角 Token */
@Immutable
data class YuliangRadius(
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val innerCard: Dp = 14.dp,
    val key: Dp = 14.dp,
    val md: Dp = 16.dp,
    val card: Dp = 20.dp,
    val cardLarge: Dp = 24.dp,
    val sheetTop: Dp = 28.dp,
    val pill: Dp = 999.dp,
)

val LocalYuliangSpacing = staticCompositionLocalOf { YuliangSpacing() }
val LocalYuliangRadius = staticCompositionLocalOf { YuliangRadius() }
