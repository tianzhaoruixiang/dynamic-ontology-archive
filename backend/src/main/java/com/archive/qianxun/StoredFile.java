package com.archive.qianxun;

record StoredFile(long userId, String filename, byte[] buffer, String content) {
}
