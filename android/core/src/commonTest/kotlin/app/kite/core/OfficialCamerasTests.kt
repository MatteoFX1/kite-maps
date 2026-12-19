package app.kite.core

import kotlin.test.*

class OfficialCamerasTests {
    // Two entries as the DGT's list has them (trimmed of names), one average section and one fixed camera.
    private val sample = """
<_0:predefinedLocationSet id="GUID_Inventario_CinemometrosVelocidadMedia">
<_0:predefinedLocation id="GUID_CVM_161274"><_0:predefinedLocationName><_0:value lang="es">CVM_161274</_0:value></_0:predefinedLocationName>
<_0:predefinedLocation xsi:type="_0:Linear"><_0:tpeglinearLocation><_0:tpegDirection>unknown</_0:tpegDirection>
<_0:to xsi:type="_0:TPEGNonJunctionPoint"><_0:pointCoordinates><_0:latitude>41.6192</_0:latitude><_0:longitude>-0.9496</_0:longitude></_0:pointCoordinates></_0:to>
<_0:from xsi:type="_0:TPEGNonJunctionPoint"><_0:pointCoordinates><_0:latitude>41.6088</_0:latitude><_0:longitude>-0.915697</_0:longitude></_0:pointCoordinates></_0:from>
</_0:tpeglinearLocation></_0:predefinedLocation></_0:predefinedLocation>
</_0:predefinedLocationSet>
<_0:predefinedLocationSet id="GUID_Inventario_CabinasCinemometro">
<_0:predefinedLocation id="GUID_CABINACINEMOMETRO_120001"><_0:predefinedLocationName><_0:value lang="es">CABINACINEMOMETRO_120001</_0:value></_0:predefinedLocationName>
<_0:predefinedLocation xsi:type="_0:Point"><_0:tpegpointLocation xsi:type="_0:TPEGSimplePoint">
<_0:point xsi:type="_0:TPEGNonJunctionPoint"><_0:pointCoordinates><_0:latitude>41.30326</_0:latitude><_0:longitude>-1.94488</_0:longitude></_0:pointCoordinates></_0:point>
</_0:tpegpointLocation></_0:predefinedLocation></_0:predefinedLocation>
</_0:predefinedLocationSet>
"""

    @Test fun parsesBothKinds() {
        val cams = OfficialCameras.parseDgt(sample)
        assertEquals(3, cams.size)
        assertTrue(cams[0].average && cams[1].average)
        assertFalse(cams[2].average)
        assertEquals(41.30326, cams[2].location.lat, 1e-6)
        assertTrue(cams.all { WazeCameras.isWaze(it) })   // they travel with Waze's cameras
        assertEquals(cams.size, cams.map { it.id }.toSet().size)
    }

    @Test fun findsEveryEntryInABigFile() {
        // The real list is megabytes with hundreds of entries: every one found, with or without a prefix.
        val one = sample.substringAfter("<_0:predefinedLocationSet id=\"GUID_Inventario_CabinasCinemometro\">").substringBefore("</_0:predefinedLocationSet>")
        val big = buildString {
            append("<root>")
            repeat(400) { i -> append(one.replace("120001", "${200000 + i}").replace("41.30326", "${41.0 + i * 0.001}")) }
            append("<predefinedLocation id=\"PLAIN\"><latitude>40.1</latitude><longitude>-3.5</longitude></predefinedLocation>")
            append("</root>")
        }
        assertEquals(401, OfficialCameras.entries(big).size)
        assertEquals(401, OfficialCameras.parseDgt(big).size)
    }

    @Test fun onlySpain() {
        assertTrue(OfficialCameras.touchesSpain(listOf(LatLng(40.4, -3.7))))
        assertFalse(OfficialCameras.touchesSpain(listOf(LatLng(50.9, -1.4))))
    }
}
