package com.mimore.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MimoreTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MimoreColors.PaperWhite,
                ) { innerPadding ->
                    MimoreBootstrapScreen(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun MimoreBootstrapScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "MIMORE · PHASE 1 MVP",
            style = MaterialTheme.typography.labelMedium,
            color = MimoreColors.GraphiteGray,
        )
        Text(
            text = "Your quiet phone operator.",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkBlack,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MimoreColors.CardStock,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MimoreColors.InkBlack),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "STEP 1 · FOUNDATION READY",
                    style = MaterialTheme.typography.labelMedium,
                    color = MimoreColors.InkBlack,
                )
                Text(
                    text = "Monochrome paper theme, permissions manifest, and Hilt DI scaffolded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MimoreColors.GraphiteGray,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MimoreBootstrapPreview() {
    MimoreTheme {
        MimoreBootstrapScreen(modifier = Modifier.padding(24.dp))
    }
}
