package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.IosInsetGroupedCard
import com.example.ui.components.IosSettingsIconBadge
import com.example.ui.components.iosBounceClick
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(
    strings: UiStrings,
    onRequestPermissionsAndFinish: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()

    val pages = listOf(
        OnboardingPageData(
            imageRes = R.drawable.img_onboard_bt_mic_1796044927609,
            title = strings.onboardPage1Title,
            body = strings.onboardPage1Body,
        ),
        OnboardingPageData(
            imageRes = R.drawable.img_onboard_auto_connect_1796044934362,
            title = strings.onboardPage2Title,
            body = strings.onboardPage2Body,
        ),
        OnboardingPageData(
            imageRes = R.drawable.img_onboard_permissions_1796044933621,
            title = strings.onboardPage3Title,
            body = strings.onboardPage3Body,
            showPermissionRows = true,
        ),
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ios.groupedBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Top Skip bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = onSkip,
                modifier = Modifier.testTag("onboarding_skip_button"),
            ) {
                Text(
                    text = strings.onboardSkip,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ios.blue,
                )
            }
        }

        // Swipeable 3-page pager
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 520.dp),
        ) { pageIdx ->
            val page = pages[pageIdx]
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(id = page.imageRes),
                    contentDescription = page.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .shadow(
                            elevation = if (ios.isDark) 0.dp else 14.dp,
                            shape = RoundedCornerShape(28.dp),
                            ambientColor = Color.Black.copy(alpha = 0.08f),
                            spotColor = Color.Black.copy(alpha = 0.12f),
                        )
                        .clip(RoundedCornerShape(28.dp)),
                )

                Spacer(modifier = Modifier.height(28.dp))

                Text(
                    text = page.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = ios.labelPrimary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = page.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ios.labelSecondary,
                    textAlign = TextAlign.Center,
                )

                if (page.showPermissionRows) {
                    Spacer(modifier = Modifier.height(18.dp))
                    IosInsetGroupedCard(cornerRadius = 20.dp) {
                        PermissionExplainRow(
                            icon = Icons.Rounded.Bluetooth,
                            tint = ios.blue,
                            text = strings.onboardPermBt,
                        )
                        PermissionExplainRow(
                            icon = Icons.Rounded.Mic,
                            tint = ios.green,
                            text = strings.onboardPermMic,
                        )
                        PermissionExplainRow(
                            icon = Icons.Rounded.Notifications,
                            tint = ios.orange,
                            text = strings.onboardPermNotif,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Animated pill page indicator
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(pages.size) { index ->
                val selected = pagerState.currentPage == index
                val width by animateDpAsState(
                    targetValue = if (selected) 24.dp else 8.dp,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "dot_w_$index",
                )
                val color by animateColorAsState(
                    targetValue = if (selected) ios.blue else ios.separator,
                    label = "dot_c_$index",
                )
                Box(
                    modifier = Modifier
                        .height(8.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(color),
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        val isLastPage = pagerState.currentPage == pages.lastIndex
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = ios.blue,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .height(54.dp)
                .testTag("onboarding_primary_button")
                .iosBounceClick {
                    if (isLastPage) {
                        onRequestPermissionsAndFinish()
                    } else {
                        scope.launch {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        }
                    }
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = if (isLastPage) strings.onboardGrantAndStart else strings.onboardNext,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color(0xFF04140B),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionExplainRow(
    icon: ImageVector,
    tint: Color,
    text: String,
) {
    val ios = LocalIosColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosSettingsIconBadge(icon = icon, tint = tint)
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = ios.labelPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

private data class OnboardingPageData(
    val imageRes: Int,
    val title: String,
    val body: String,
    val showPermissionRows: Boolean = false,
)
