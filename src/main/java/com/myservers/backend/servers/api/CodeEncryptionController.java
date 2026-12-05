package com.myservers.backend.servers.api;

import com.myservers.backend.servers.services.CodeKeyRotation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Key rotation of the stored codes (KEY_ROTATION.md): how many values are under the active key, and the
 * re-encryption of the others. Answers NO_ACTIVE_KEY (409) while no key ring is configured.
 */
@RestController
@RequestMapping("/api/v1/servers/admin/code-encryption")
@PreAuthorize("hasAuthority('ADMIN')")
@RequiredArgsConstructor
public class CodeEncryptionController {

    private final CodeKeyRotation rotation;

    @GetMapping
    public CodeKeyRotation.Status status() {
        return rotation.status();
    }

    @PostMapping("/re-encrypt")
    public CodeKeyRotation.Result reEncrypt() {
        return rotation.reEncrypt();
    }
}
