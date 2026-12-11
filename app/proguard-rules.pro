# PDFBox checks for these optional codecs before using them. Android PdfRenderer
# renders previews, and the original PDF export copies the encoded image streams.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder
