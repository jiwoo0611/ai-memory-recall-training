package com.konkuk.memory.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import software.amazon.awssdk.services.s3.S3Client;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;

class VerificationBoundedStorageTest {
    @TempDir Path root;
    FileStorageService storage() { return new FileStorageService(new DefaultListableBeanFactory().getBeanProvider(S3Client.class), "", "local", root.toString()); }
    @Test void readsSyntheticLocalPhotoWithoutModifyingIt() throws Exception {
        byte[] photo=VerificationPhase3Fixtures.png(2,2);Files.write(root.resolve("fixture.png"),photo);
        assertThat(storage().loadBounded("fixture.png",photo.length)).containsExactly(photo);
        assertThat(Files.readAllBytes(root.resolve("fixture.png"))).containsExactly(photo);
    }
    @Test void rejectsOversizedFileBeforeReadingContents() throws Exception {
        Files.write(root.resolve("large.png"),new byte[101]);
        assertThatThrownBy(()->storage().loadBounded("large.png",100)).isInstanceOf(FileStorageService.StoredFileTooLargeException.class);
    }
    @Test void blocksPathEscapeAndMissingFile() {
        assertThatThrownBy(()->storage().loadBounded("../outside.png",100)).isInstanceOf(java.io.IOException.class);
        assertThatThrownBy(()->storage().loadBounded("missing.png",100)).isInstanceOf(java.io.IOException.class);
    }
}
