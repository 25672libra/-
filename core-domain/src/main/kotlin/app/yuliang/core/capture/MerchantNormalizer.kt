package app.yuliang.core.capture

/**
 * 商户名称归一化：剥离渠道前缀、分店括号、公司后缀并拦截泛化噪声词，
 * 生成适合 (matchKey, txType) 精确学习的稳定键。
 */
object MerchantNormalizer {

    private val CHANNEL_PREFIXES = listOf(
        "扫二维码付款-", "扫码付款-", "付款给", "财付通-", "微信支付-", "支付宝-",
        "云闪付-", "银联-", "美团支付-", "京东支付-", "网联-", "快捷支付-",
        "财付通", "微信支付", "支付宝", "云闪付", "网联",
    )

    private val BRANCH_SUFFIX_REGEX = Regex(
        "[（(][^）)]*(?:店|分店|直营|旗舰|专卖|官方|总店|广场|路|区|市)[）)]$",
    )

    private val ORDER_SUFFIX_REGEX = Regex("(?:[-#]?no\\.?\\d+|\\d{4,})$", RegexOption.IGNORE_CASE)

    private val CORP_SUFFIXES = listOf(
        "餐饮管理有限责任公司", "餐饮管理有限公司", "电子商务有限公司",
        "网络科技有限公司", "科技有限公司", "有限责任公司", "股份有限公司",
        "有限公司", "工作室", "个体工商户", "商贸行", "经营部",
    )

    private val NOISE_ONLY_KEYS = setOf(
        "微信", "微信支付", "微信收款", "微信退款", "微信红包",
        "支付宝", "支付宝付款", "支付宝收款", "支付宝退款", "支付宝红包",
        "云闪付", "云闪付商户", "财付通", "银联", "快捷支付",
        "商户", "商家", "个人", "未知", "收款方", "消费", "转账", "红包", "退款", "银行卡",
        "工商银行", "农业银行", "中国银行", "建设银行", "交通银行",
        "招商银行", "邮储银行", "平安银行", "浦发银行", "中信银行",
        "光大银行", "民生银行", "兴业银行", "广发银行", "华夏银行",
    )

    fun normalize(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""

        s = s.replace('（', '(')
            .replace('）', ')')
            .replace('—', '-')
            .replace("　", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        var changed = true
        while (changed) {
            changed = false
            for (prefix in CHANNEL_PREFIXES) {
                if (s.startsWith(prefix, ignoreCase = true) && s.length > prefix.length) {
                    s = s.substring(prefix.length).trimStart('-', ':', '：', ' ')
                    changed = true
                }
            }
        }

        s = BRANCH_SUFFIX_REGEX.replace(s, "").trim()
        s = ORDER_SUFFIX_REGEX.replace(s, "").trim()

        for (suffix in CORP_SUFFIXES) {
            if (s.endsWith(suffix) && s.length > suffix.length + 1) {
                s = s.removeSuffix(suffix).trim()
                break
            }
        }

        val cleaned = s
            .replace(Regex("[·•*\\s]+"), "")
            .trim('-', '_', '.', '/')
            .lowercase()

        if (cleaned.length < 2) return ""
        if (cleaned in NOISE_ONLY_KEYS || s.lowercase() in NOISE_ONLY_KEYS) return ""
        return cleaned
    }
}
