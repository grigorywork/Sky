package com.mss9ln.sky

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle

internal fun importPdfContent(
    destination: PDDocument,
    source: PDPage,
    cloner: PDFCloneUtility,
    mediaBox: PDRectangle = source.mediaBox,
    cropBox: PDRectangle = source.cropBox,
    rotation: Int = source.rotation,
    userUnit: Float = source.userUnit,
): PDPage {
    val content = PDPage(mediaBox).apply {
        this.cropBox = cropBox
        this.rotation = rotation
        if (userUnit != 1f) this.userUnit = userUnit
        setContents(source.contentStreams.asSequence().toList())
    }
    val imported = destination.importPage(content)
    source.resources?.let { resources ->
        imported.resources = PDResources(cloner.cloneForNewDocument(resources) as COSDictionary)
    }
    source.cosObject.getDictionaryObject(COSName.GROUP)?.let { group ->
        imported.cosObject.setItem(COSName.GROUP, cloner.cloneForNewDocument(group))
    }
    return imported
}
