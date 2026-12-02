package app.yuliang.android.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalGroceryStore
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector

data class CategoryIconOption(
    val key: String,
    val label: String,
    val icon: ImageVector,
)

/**
 * 语义准确的 Material Rounded 图标注册表（修正静态设计图中餐饮/交通图标错误）。
 */
object CategoryIconRegistry {

    val allOptions: List<CategoryIconOption> = listOf(
        CategoryIconOption("restaurant", "餐饮", Icons.Rounded.Restaurant),
        CategoryIconOption("transport", "交通", Icons.Rounded.DirectionsBus),
        CategoryIconOption("subscription", "订阅", Icons.Rounded.Autorenew),
        CategoryIconOption("entertainment", "娱乐", Icons.Rounded.PlayCircle),
        CategoryIconOption("shopping", "购物", Icons.Rounded.ShoppingBag),
        CategoryIconOption("grocery", "日用", Icons.Rounded.LocalGroceryStore),
        CategoryIconOption("medical", "医疗", Icons.Rounded.MedicalServices),
        CategoryIconOption("home", "住房", Icons.Rounded.Home),
        CategoryIconOption("phone", "通讯", Icons.Rounded.PhoneAndroid),
        CategoryIconOption("education", "教育", Icons.Rounded.School),
        CategoryIconOption("devices", "数码", Icons.Rounded.Devices),
        CategoryIconOption("gift", "红包", Icons.Rounded.CardGiftcard),
        CategoryIconOption("salary", "工资", Icons.Rounded.Payments),
        CategoryIconOption("savings", "生活费", Icons.Rounded.Savings),
        CategoryIconOption("work", "兼职", Icons.Rounded.Work),
        CategoryIconOption("refund", "退款", Icons.Rounded.Replay),
        CategoryIconOption("fx", "汇兑", Icons.Rounded.CurrencyExchange),
        CategoryIconOption("other", "其他", Icons.Rounded.MoreHoriz),
    )

    private val byKey = allOptions.associateBy { it.key }

    fun resolve(iconKey: String, categoryName: String): ImageVector {
        if (iconKey.isNotBlank()) {
            byKey[iconKey]?.let { return it.icon }
        }
        val name = categoryName.trim()
        return when {
            name.contains("餐") || name.contains("食") || name.contains("咖啡") || name.contains("吃") -> Icons.Rounded.Restaurant
            name.contains("交") || name.contains("车") || name.contains("出行") || name.contains("铁") -> Icons.Rounded.DirectionsBus
            name.contains("订") || name.contains("会员") -> Icons.Rounded.Autorenew
            name.contains("娱") || name.contains("影") || name.contains("游") -> Icons.Rounded.PlayCircle
            name.contains("购") || name.contains("服") || name.contains("买") -> Icons.Rounded.ShoppingBag
            name.contains("日") || name.contains("百货") || name.contains("超") -> Icons.Rounded.LocalGroceryStore
            name.contains("医") || name.contains("药") -> Icons.Rounded.MedicalServices
            name.contains("住") || name.contains("房") || name.contains("水电") -> Icons.Rounded.Home
            name.contains("通") || name.contains("话费") || name.contains("网") -> Icons.Rounded.PhoneAndroid
            name.contains("教") || name.contains("学") || name.contains("书") -> Icons.Rounded.School
            name.contains("数") || name.contains("机") -> Icons.Rounded.Devices
            name.contains("红包") || name.contains("礼") -> Icons.Rounded.CardGiftcard
            name.contains("工资") || name.contains("薪") || name.contains("奖") -> Icons.Rounded.Payments
            name.contains("生活") || name.contains("理财") || name.contains("储") -> Icons.Rounded.Savings
            name.contains("兼职") || name.contains("副业") -> Icons.Rounded.Work
            name.contains("退") -> Icons.Rounded.Replay
            name.contains("汇兑") || name.contains("汇率") || name.contains("换汇") -> Icons.Rounded.CurrencyExchange
            else -> Icons.Rounded.MoreHoriz
        }
    }

    fun transferIcon(): ImageVector = Icons.Rounded.SwapHoriz
    fun adjustmentIcon(): ImageVector = Icons.Rounded.Tune
    fun walletIcon(): ImageVector = Icons.Rounded.AccountBalanceWallet
}
