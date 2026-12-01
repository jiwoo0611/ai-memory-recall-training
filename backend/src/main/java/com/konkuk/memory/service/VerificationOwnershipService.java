package com.konkuk.memory.service;

import com.konkuk.memory.entity.Photo;
import com.konkuk.memory.exception.ApiException;
import com.konkuk.memory.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly = true)
public class VerificationOwnershipService {
    private final AlbumRepository albums;
    private final PhotoRepository photos;
    public VerificationOwnershipService(AlbumRepository albums, PhotoRepository photos) { this.albums = albums; this.photos = photos; }
    public void album(long user, long album) { albums.findByIdAndUser_Id(album, user).orElseThrow(VerificationOwnershipService::missing); }
    public Photo photo(long user, long album, long photo) {
        album(user, album);
        return photos.findByIdAndAlbum_IdAndUser_Id(photo, album, user).orElseThrow(VerificationOwnershipService::missing);
    }
    public static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND, "VERIFICATION_SOURCE_NOT_FOUND", "검증 대상 정보를 찾을 수 없습니다."); }
}
