package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.ai.provider.providers.openai.OfficialOpenAICacheTtl
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import me.rerere.ai.provider.providers.openai.officialTier
import me.rerere.ai.provider.providers.openai.withOfficialTier
import me.rerere.ai.provider.providers.openai.supportsOfficialFlex
import me.rerere.ai.provider.providers.openai.supportsOfficialCacheLifetime
import me.rerere.ai.provider.providers.openai.officialCacheTtl
import me.rerere.ai.provider.providers.openai.withOfficialCacheTtl
import me.rerere.rikkahub.ui.components.ui.SettingInfo

@Composable
internal fun OfficialTextControls(provider: ProviderSetting?, model: Model, onChange: (Model) -> Unit) {
    if (!provider.isOfficialOpenAI() || model.type != ModelType.CHAT) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("官方 API · 处理档位")
            SettingInfo("处理档位说明") {
                Text(if (model.supportsOfficialFlex())
                    "默认 Flex，可能较慢；容量不足只有限重试，不自动换标准价。"
                    else "此模型的 Flex 未确认或不支持，不发送 Flex 参数。",
                    style = MaterialTheme.typography.bodySmall)
                Text("实际档位以响应回执为准；用量仅按官方标价估算。常规请求不保存响应，但不代表供应商无安全日志。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(null, OfficialOpenAITier.AUTO, OfficialOpenAITier.STANDARD, OfficialOpenAITier.FLEX).forEach { tier ->
                val custom = model.customBodies.any { it.key == "service_tier" }
                FilterChip(
                    selected = model.officialTier() == tier,
                    enabled = tier != OfficialOpenAITier.FLEX || model.supportsOfficialFlex(),
                    onClick = { onChange(model.withOfficialTier(tier)) },
                    label = { Text(when (tier) {
                        null -> if (custom) "自定义" else if (model.supportsOfficialFlex()) "默认 · Flex" else "默认"
                        OfficialOpenAITier.AUTO -> "自动"
                        OfficialOpenAITier.STANDARD -> "标准"
                        OfficialOpenAITier.FLEX -> "Flex · 省费"
                    }) },
                )
            }
        }
        if (provider is ProviderSetting.OpenAI && provider.useResponseApi && model.supportsOfficialCacheLifetime()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("默认缓存时长")
                SettingInfo("缓存说明") {
                    Text("30 分钟 / 12 小时的写入分别按普通输入价的 1.25 / 2.5 倍；读取优惠相同。分段和自定义请求体优先。不自动保活。",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OfficialOpenAICacheTtl.entries.forEach { ttl ->
                    FilterChip(selected = model.officialCacheTtl() == ttl,
                        onClick = { onChange(model.withOfficialCacheTtl(ttl)) },
                        label = { Text(if (ttl == OfficialOpenAICacheTtl.LONG) "12 小时" else "30 分钟") })
                }
            }
        } else if (provider is ProviderSetting.OpenAI && !provider.useResponseApi && model.supportsOfficialCacheLifetime()) {
            Text("12 小时缓存需使用 Responses API", style = MaterialTheme.typography.bodySmall)
        }
    }
}
