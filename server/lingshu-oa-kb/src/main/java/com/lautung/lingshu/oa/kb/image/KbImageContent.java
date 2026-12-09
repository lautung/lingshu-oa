package com.lautung.lingshu.oa.kb.image;

/** 读取到的知识库正文图片字节及其魔数确认后的 Content-Type。 */
public record KbImageContent(byte[] content, String contentType) {
}
