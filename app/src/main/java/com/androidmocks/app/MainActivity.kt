package com.androidmocks.app

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.Scene

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { FoundationScreen(Scene()) { startActivity(Intent(this, FixtureActivity::class.java)) } } }
    }
}

@Composable
private fun FoundationScreen(scene: Scene, openFixture: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.foundation_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.foundation_status), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.foundation_description))
            Text(stringResource(R.string.canvas_dimensions, scene.canvas.width, scene.canvas.height))
            Button(onClick = openFixture) { Text(stringResource(R.string.open_fixture)) }
        }
    }
}
