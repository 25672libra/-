package app.yuliang.core.importer

import app.yuliang.core.model.TransactionType

/**
 * 账单导入基础分类推测器（基于支付宝官方分类与交易对手/商品关键词）。
 */
object CategoryClassifier {

    private val alipayMapping = listOf(
        "餐饮美食" to "餐饮",
        "交通出行" to "交通",
        "日用百货" to "日用",
        "服饰装扮" to "购物",
        "美容美发" to "购物",
        "家居家装" to "住房",
        "住房物业" to "住房",
        "充值缴费" to "通讯",
        "文化休闲" to "娱乐",
        "运动户外" to "娱乐",
        "医疗健康" to "医疗",
        "教育培训" to "教育",
        "数码电器" to "数码",
        "爱车养车" to "交通",
        "母婴亲子" to "日用",
        "宠物" to "日用",
        "转账红包" to "转账红包",
        "亲友代付" to "转账红包",
        "收入" to "工资",
        "工资" to "工资",
        "退款" to "退款",
    )

    private val expenseKeywords = listOf(
        listOf("美团", "饿了么", "肯德基", "麦当劳", "星巴克", "瑞幸", "奶茶", "咖啡", "食堂", "餐饮", "饭", "面", "火锅", "烧烤", "外卖", "早餐", "午餐", "晚餐") to "餐饮",
        listOf("滴滴", "高德", "打车", "地铁", "公交", "铁路", "12306", "火车", "机票", "航", "加油", "停车", "高速", "单车", "出行") to "交通",
        listOf("超市", "便利店", "全家", "罗森", "7-11", "盒马", "山姆", "沃尔玛", "永辉", "百货", "菜场", "生鲜") to "日用",
        listOf("淘宝", "天猫", "京东", "拼多多", "唯品会", "服饰", "鞋", "淘宝闪购") to "购物",
        listOf("话费", "流量", "联通", "移动", "电信", "宽带") to "通讯",
        listOf("房租", "水费", "电费", "燃气", "物业", "供暖") to "住房",
        listOf("医院", "药房", "药店", "诊所", "体检", "挂号") to "医疗",
        listOf("电影", "游戏", "Steam", "网易云", "QQ音乐", "会员", "视频", "演出") to "娱乐",
        listOf("书", "课程", "考试", "培训", "文具") to "教育",
        listOf("苹果", "Apple", "华为", "小米", "数码", "电脑", "手机") to "数码",
    )

    private val incomeKeywords = listOf(
        listOf("工资", "薪资", "薪酬", "奖金", "年终奖", "补贴") to "工资",
        listOf("兼职", "稿费", "劳务", "外快") to "兼职",
        listOf("生活费", "零花钱", "家人") to "生活费",
        listOf("利息", "分红", "理财", "收益") to "理财收益",
    )

    fun suggestCategoryName(
        type: TransactionType,
        alipayCategory: String,
        counterparty: String,
        goods: String,
        isRefundIncome: Boolean,
    ): String {
        if (isRefundIncome && type == TransactionType.INCOME) return "退款"

        val cleanAlipay = alipayCategory.trim()
        if (cleanAlipay.isNotEmpty()) {
            alipayMapping.firstOrNull { (key, _) -> cleanAlipay.contains(key) }?.let { return it.second }
        }

        val combined = "$counterparty $goods".lowercase()
        val table = if (type == TransactionType.INCOME) incomeKeywords else expenseKeywords
        for ((keywords, categoryName) in table) {
            if (keywords.any { combined.contains(it.lowercase()) }) {
                return categoryName
            }
        }
        return "其他"
    }
}
