package xyz.avhar.cancap

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import xyz.avhar.cancap.ui.theme.CANCapTheme

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: CANCapViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel = ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application)
        )[CANCapViewModel::class.java]

        setContent {
            CANCapTheme {
                CANCapApp(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.refreshAdapterState()
    }
}
