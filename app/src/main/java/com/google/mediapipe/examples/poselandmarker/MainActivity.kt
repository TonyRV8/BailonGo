package com.google.mediapipe.examples.poselandmarker

import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.navigation.findNavController
import com.google.mediapipe.examples.poselandmarker.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var activityMainBinding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var drawerLayout: DrawerLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activityMainBinding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(activityMainBinding.root)

        drawerLayout = activityMainBinding.drawerLayout

        activityMainBinding.navView.setNavigationItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_catalogo -> {
                    val navController = findNavController(R.id.fragment_container)
                    navController.navigate(R.id.catalog_fragment)
                }
                R.id.nav_perfil -> {
                    Toast.makeText(this, "Próximamente: Mi Perfil", Toast.LENGTH_SHORT).show()
                }
                R.id.nav_configuracion -> {
                    Toast.makeText(this, "Próximamente: Configuración", Toast.LENGTH_SHORT).show()
                }
            }
            drawerLayout.closeDrawers()
            true
        }
    }

    fun openDrawer() {
        drawerLayout.openDrawer(GravityCompat.START)
    }

    override fun onBackPressed() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            drawerLayout.closeDrawers()
        } else {
            super.onBackPressed()
        }
    }
}
