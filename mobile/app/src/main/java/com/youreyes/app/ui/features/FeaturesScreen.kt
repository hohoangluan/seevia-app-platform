package com.youreyes.app.ui.features

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.youreyes.app.ui.components.RowCard
import com.youreyes.app.ui.components.ScreenShell
import com.youreyes.app.ui.components.SectionLabel
import com.youreyes.app.ui.theme.accentColor
import com.youreyes.app.ui.theme.accentTextColor
import com.youreyes.app.ui.theme.borderColor
import com.youreyes.app.ui.theme.dangerColor
import com.youreyes.app.ui.theme.inkColor
import com.youreyes.app.ui.theme.mutedColor
import com.youreyes.app.ui.theme.shadowColor
import com.youreyes.app.ui.theme.successColor
import com.youreyes.app.ui.theme.surfaceColor
import com.youreyes.app.ui.theme.warningColor

data class SmartFeatureItem(
    val title: String,
    val subtitle: String,
    val category: String,
    val icon: ImageVector,
    val tone: FeatureTone,
)

/**
 * A colour role, not a colour. This list is a top-level `val`, so it cannot hold
 * a theme colour — those are resolved per composition and would be wrong the
 * moment high contrast is switched on. The row resolves the role when it draws.
 */
enum class FeatureTone { ACCENT, ACCENT_STRONG, SUCCESS, WARNING, DANGER, INK }

@Composable
private fun FeatureTone.color(): Color = when (this) {
    FeatureTone.ACCENT -> accentTextColor
    FeatureTone.ACCENT_STRONG -> accentColor
    FeatureTone.SUCCESS -> successColor
    FeatureTone.WARNING -> warningColor
    FeatureTone.DANGER -> dangerColor
    FeatureTone.INK -> inkColor
}

private val glassesFeatures = listOf(
    SmartFeatureItem(
        title = "Điều Hướng Âm Thanh",
        subtitle = "Nói điểm đến và kiểm tra lại địa chỉ khi nghe chỉ dẫn. Cần có mạng và vị trí.",
        category = "Di chuyển",
        icon = Icons.Default.LocationOn,
        tone = FeatureTone.ACCENT_STRONG,
    ),
    SmartFeatureItem(
        title = "Phát Nhạc & Thư Giãn",
        subtitle = "Yêu cầu phát nhạc trên điện thoại đã liên kết. Cần cài ứng dụng nhạc tương thích.",
        category = "Giải trí",
        icon = Icons.Default.PlayArrow,
        tone = FeatureTone.ACCENT,
    ),
    SmartFeatureItem(
        title = "Đọc Chữ & Sách Báo",
        subtitle = "Hướng kính vào trang giấy hoặc biển hiệu, giữ yên và nói “Đọc chữ”. Nếu chưa rõ, thử đổi góc.",
        category = "Hỗ trợ đọc",
        icon = Icons.Default.Info,
        tone = FeatureTone.SUCCESS,
    ),
    SmartFeatureItem(
        title = "Mô Tả Cảnh Quan AI",
        subtitle = "Hỏi “Trước mặt tôi có gì?”. Kính có thể bỏ sót vật cản ngoài khung hình hoặc khi ảnh mờ.",
        category = "Thị giác AI",
        icon = Icons.Default.Face,
        tone = FeatureTone.WARNING,
    ),
    SmartFeatureItem(
        title = "Tìm Đồ Vật Thất Lạc",
        subtitle = "Nói tên vật cần tìm, rồi quay đầu chậm. Hướng trong ảnh chưa cho biết vật có trong tầm tay.",
        category = "Thị giác AI",
        icon = Icons.Default.Search,
        tone = FeatureTone.DANGER,
    ),
    SmartFeatureItem(
        title = "Trợ Lý Chatbot AI",
        subtitle = "Đặt câu hỏi ngắn khi có mạng. Kiểm tra lại thông tin quan trọng trước khi dùng.",
        category = "Trợ lý AI",
        icon = Icons.Default.Star,
        tone = FeatureTone.INK,
    ),
)

@Composable
fun FeaturesScreen(
    modifier: Modifier = Modifier,
) {
    ScreenShell(modifier = modifier) {
        // Header Banner
        FeaturesBanner()

        SectionLabel(text = "Những việc kính làm được")

        glassesFeatures.forEach { item ->
            RowCard(
                title = item.title,
                subtitle = item.subtitle,
                icon = item.icon,
                iconTone = item.tone.color(),
                onClick = null, // Features executed by glasses directly
            )
        }
    }
}

@Composable
private fun FeaturesBanner() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(22.dp),
                spotColor = shadowColor,
            )
            .semantics(mergeDescendants = true) { heading() },
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor),
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "Kính SeeVia làm được gì",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Black,
                    color = inkColor,
                ),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Giữ nút trên kính, nói “Mấy giờ rồi?” rồi thả nút để nghe trả lời.",
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = mutedColor,
                ),
            )
        }
    }
}
