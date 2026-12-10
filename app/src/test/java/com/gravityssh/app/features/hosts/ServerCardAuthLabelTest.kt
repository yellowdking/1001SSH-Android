package com.gravityssh.app.features.hosts

import com.gravityssh.app.core.AuthType
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgSuccess
import com.gravityssh.app.shared.theme.AgViolet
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
