package com.justjeffhq.chm.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONObject

data class DeepLinkSpec(
    val primaryAction: String,
    val targetPackage: String?,
    val packageScoped: Boolean,
    val fallbackAction: String
)

data class OemRule(
    val id: String,
    val manufacturer: String,
    val minApi: Int,
    val maxApi: Int?,
    val category: String,
    val severity: String,
    val title: String,
    val description: String,
    val remediationSteps: List<String>,
    val deepLink: DeepLinkSpec
)

object OemRulesRepository {

    fun loadApplicableRules(context: Context): List<OemRule> {
        val rawJson = context.assets.open("oem_rules.json")
            .bufferedReader()
            .use { it.readText() }

        val root = JSONObject(rawJson)
        val rulesArray = root.getJSONArray("rules")
        val currentManufacturer = Build.MANUFACTURER.lowercase()
        val currentApi = Build.VERSION.SDK_INT

        val matchedRules = mutableListOf<OemRule>()

        for (i in 0 until rulesArray.length()) {
            val obj = rulesArray.getJSONObject(i)
            val manufacturer = obj.getString("manufacturer").lowercase()
            val minApi = obj.getInt("min_api")
            val maxApi = if (obj.isNull("max_api")) null else obj.getInt("max_api")

            val matchesBrand = manufacturer == "*" || manufacturer == currentManufacturer
            val matchesApi = currentApi >= minApi && (maxApi == null || currentApi <= maxApi)

            if (matchesBrand && matchesApi) {
                val stepsJson = obj.getJSONArray("remediation_steps")
                val steps = List(stepsJson.length()) { idx -> stepsJson.getString(idx) }

                val linkObj = obj.getJSONObject("deep_link")
                val deepLink = DeepLinkSpec(
                    primaryAction = linkObj.getString("primary_action"),
                    targetPackage = if (linkObj.isNull("target_package")) null else linkObj.getString("target_package"),
                    packageScoped = linkObj.getBoolean("package_scoped"),
                    fallbackAction = linkObj.getString("fallback_action")
                )

                matchedRules.add(
                    OemRule(
                        id = obj.getString("id"),
                        manufacturer = manufacturer,
                        minApi = minApi,
                        maxApi = maxApi,
                        category = obj.getString("category"),
                        severity = obj.getString("severity"),
                        title = obj.getString("title"),
                        description = obj.getString("description"),
                        remediationSteps = steps,
                        deepLink = deepLink
                    )
                )
            }
        }
        return matchedRules
    }

    /**
     * Safely resolves the primary Settings intent, falling back if the OEM stripped it.
     */
    fun launchDeepLink(context: Context, spec: DeepLinkSpec) {
        val primaryIntent = Intent(spec.primaryAction).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (spec.packageScoped && !spec.targetPackage.isNullOrBlank()) {
                data = Uri.fromParts("package", spec.targetPackage, null)
            }
        }

        val pm = context.packageManager
        val intentToLaunch = if (primaryIntent.resolveActivity(pm) != null) {
            primaryIntent
        } else {
            Intent(spec.fallbackAction).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        runCatching {
            context.startActivity(intentToLaunch)
        }
    }
}
