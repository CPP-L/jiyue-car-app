package com.lin0721.linmusic.desktop.data

import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.desktop.platform.chooseFile
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream

// 与移动端裁剪参数一致：1:1、JPEG 质量 90、长边不超过 1024
object CoverImage {

    const val MAX_EDGE = 1024
    private const val MAX_FILE_BYTES = 30L * 1024 * 1024
    private const val JPEG_QUALITY = 0.9f

    // 居中裁成正方形后缩放，透明背景铺白
    fun prepareJpeg(file: File): Result<ByteArray> = runCatching {
        val d = AppI18n.current.desktop
        require(file.isFile && file.length() in 1..MAX_FILE_BYTES) { d.imageLoadInvalidOrTooLarge }
        val source = ImageIO.read(file) ?: throw IllegalArgumentException(d.imageReadUnsupportedFormat)
        encodeJpeg(squareFit(source, MAX_EDGE))
    }

    // 内嵌封面转缩略图：按目标尺寸隔点解码并走内存流，避免大图全量解码与临时文件
    fun thumbnailJpeg(bytes: ByteArray, maxEdge: Int): Result<ByteArray> = runCatching {
        val d = AppI18n.current.desktop
        require(bytes.isNotEmpty() && maxEdge > 0) { d.imageProcessFailed }
        val source = decodeSubsampled(bytes, maxEdge) ?: throw IllegalArgumentException(d.imageProcessFailed)
        encodeJpeg(squareFit(source, maxEdge))
    }

    private fun decodeSubsampled(bytes: ByteArray, maxEdge: Int): BufferedImage? {
        MemoryCacheImageInputStream(bytes.inputStream()).use { stream ->
            val readers = ImageIO.getImageReaders(stream)
            if (!readers.hasNext()) return null
            val reader = readers.next()
            try {
                reader.input = stream
                val shortEdge = minOf(reader.getWidth(0), reader.getHeight(0))
                val sample = maxOf(1, shortEdge / (maxEdge * 2))
                val param = reader.defaultReadParam
                if (sample > 1) {
                    param.setSourceSubsampling(sample, sample, 0, 0)
                }
                return reader.read(0, param)
            } finally {
                reader.dispose()
            }
        }
    }

    private fun squareFit(source: BufferedImage, maxEdge: Int): BufferedImage {
        val side = minOf(source.width, source.height)
        val target = minOf(side, maxEdge)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val output = BufferedImage(target, target, BufferedImage.TYPE_INT_RGB)
        val graphics = output.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.color = java.awt.Color.WHITE
            graphics.fillRect(0, 0, target, target)
            graphics.drawImage(source, 0, 0, target, target, left, top, left + side, top + side, null)
        } finally {
            graphics.dispose()
        }
        return output
    }

    private fun encodeJpeg(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val params = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = JPEG_QUALITY
        }
        val bytes = ByteArrayOutputStream()
        try {
            MemoryCacheImageOutputStream(bytes).use { stream ->
                writer.output = stream
                writer.write(null, IIOImage(image, null, null), params)
            }
        } finally {
            writer.dispose()
        }
        return bytes.toByteArray()
    }
}

// 取消返回 null
suspend fun chooseImageFile(title: String): File? = chooseFile(title, "*.jpg;*.jpeg;*.png;*.bmp;*.gif")
