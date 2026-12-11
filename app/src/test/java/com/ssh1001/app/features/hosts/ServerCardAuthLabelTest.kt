package com.ssh1001.app.features.hosts

import com.ssh1001.app.core.AuthType
import com.ssh1001.app.shared.theme.AgAccent
import com.ssh1001.app.shared.theme.AgSuccess
import com.ssh1001.app.shared.theme.AgViolet
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerCardAuthLabelTest {
    @Test
    fun mapsAuthTypesToMinimalistChineseLabels() {
        assertEquals("密钥", formatAuthTypeLabel(AuthType.KEY))
        assertEquals("密码", formatAuthTypeLabel(AuthType.PASSWORD))
        assertEquals("密钥+密码", formatAuthTypeLabel(AuthType.BOTH))
        assertEquals("密码", formatAuthTypeLabel(""))
    }

    @Test
    fun mapsAuthTypesToDistinctColors() {
        assertEquals(AgAccent, authTypeBadgeColor(AuthType.KEY))
        assertEquals(AgSuccess, authTypeBadgeColor(AuthType.PASSWORD))
        assertEquals(AgViolet, authTypeBadgeColor(AuthType.BOTH))
    }
}
