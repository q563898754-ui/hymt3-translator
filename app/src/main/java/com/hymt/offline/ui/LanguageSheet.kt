package com.hymt.offline.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hymt.offline.data.Lang
import com.hymt.offline.data.Languages

/**
 * 2.5D 液态玻璃语言选择器：
 * 与主界面完全统一的烟熏液态玻璃面板、2.5D 凹槽搜索框与立体玻璃语种卡片。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSheet(
    title: String,
    selected: String,
    allowAuto: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }

    val filtered: List<Lang> = remember(query) {
        if (query.isBlank()) {
            Languages.popular + Languages.others
        } else {
            Languages.all.filter {
                it.zh.contains(query, true) ||
                    it.en.contains(query, true) ||
                    it.code.contains(query, true)
            }
        }
    }

    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = 0.68f)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .tactile25DSurface(
                    shape = sheetShape,
                    elevation = 24.dp,
                    topColor = Color(0xEB222632),
                    bottomColor = Color(0xF50E1016)
                )
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 20.dp)
        ) {
            // 顶部液态玻璃拉手
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f))
            )
            Spacer(Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                StatusPill(text = "102 种语言", color = Mint, showDot = false)
            }
            Spacer(Modifier.height(14.dp))
            SearchBox(query) { query = it }
            Spacer(Modifier.height(14.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (allowAuto && query.isBlank()) {
                    item(key = "auto") {
                        LangCell(
                            zh = "自动检测",
                            sub = "AUTO",
                            selected = selected == Languages.AUTO
                        ) { onSelect(Languages.AUTO) }
                    }
                }
                items(filtered, key = { it.code }) { lang ->
                    LangCell(
                        zh = lang.zh,
                        sub = lang.code.uppercase(),
                        selected = selected == lang.code
                    ) { onSelect(lang.code) }
                }
            }
            if (filtered.isEmpty()) {
                Spacer(Modifier.height(20.dp))
                Text("没有匹配的语言", color = TextDim, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SearchBox(value: String, onChange: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .recessed25DWell(CircleShape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.Search,
            contentDescription = null,
            tint = TextFaint,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text("搜索语言名称或代码（如 乌兹别克 / uz）", color = TextFaint, fontSize = 13.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = TextMain, fontSize = 14.sp),
                cursorBrush = SolidColor(Mint),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "清空搜索",
                tint = TextDim,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable { onChange("") }
            )
        }
    }
}

@Composable
private fun LangCell(zh: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .tactile25DSurface(
                shape = shape,
                accentGlow = if (selected) Mint else null,
                elevation = if (selected) 10.dp else 5.dp,
                topColor = if (selected) Color(0xCC1E302C) else Color(0xB8252934),
                bottomColor = if (selected) Color(0xD6121F1C) else Color(0xC413161E)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = zh,
                color = if (selected) Mint else TextMain,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "已选中",
                    tint = Mint,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = sub,
            color = if (selected) Mint.copy(alpha = 0.78f) else TextFaint,
            fontSize = 10.sp,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
