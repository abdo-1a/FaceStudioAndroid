package com.facestudio.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.facestudio.core.deviceprofile.DeviceProfile
import com.facestudio.core.deviceprofile.Evidence
import com.facestudio.core.deviceprofile.EvidenceStatus

@Composable
fun DeviceProfileSelector(
    profiles: List<DeviceProfile>,
    selectedProfileId: String?,
    onSelect: (DeviceProfile) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("ملف الجهاز", style = MaterialTheme.typography.headlineMedium)
        Text(
            "اختر الساعة المستهدفة. تظهر القيود مع مصدرها ودرجة توثيقها.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        profiles.forEach { profile ->
            val selected = profile.id == selectedProfileId
            Card(
                onClick = { onSelect(profile) },
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(profile.displayName, style = MaterialTheme.typography.titleLarge)
                    EvidenceLine("رمز الجهاز", profile.deviceCode)
                    EvidenceLine("الدقة كما تعرضها Huawei", profile.display.manufacturerResolution) { size ->
                        "${size.width} × ${size.height} px"
                    }
                    EvidenceLine("مساحة رسم واجهة الساعة", profile.display.watchfaceCanvas) { size ->
                        "${size.width} × ${size.height} px"
                    }
                    EvidenceLine("الشاشة", profile.display.technology)
                    EvidenceLine("معدل التحديث", profile.display.refreshRateHz) { range ->
                        "${range.minimum}–${range.maximum} Hz (LTPO)"
                    }
                    EvidenceLine("Always-On Display", profile.capabilities.alwaysOnDisplay) { value ->
                        if (value) "مدعوم حسب مواصفات Huawei" else "غير مدعوم"
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "قيود HWT: حجم الحزمة، عدد الطبقات، الخطوط وOPR غير موثقة بعد.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (selected) {
                        Text("الجهاز المحدد", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> EvidenceLine(
    label: String,
    evidence: Evidence<T>,
    format: (T) -> String = { it.toString() },
) {
    val value = evidence.value?.let(format) ?: "غير موثق"
    val provenance = when (evidence.status) {
        EvidenceStatus.VERIFIED_OFFICIAL -> "رسمي"
        EvidenceStatus.OBSERVED_SAMPLE -> "مرصود في عينات"
        EvidenceStatus.COMMUNITY_REPORT -> "تقرير مجتمعي"
        EvidenceStatus.UNKNOWN -> ""
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            listOf(value, provenance).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
