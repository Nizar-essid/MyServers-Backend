package com.myservers.backend.security.auth.dataTypes;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;


@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResetPasswordRequest  {
    private String email;
    private String  password;
    private String secret;

    /** reCAPTCHA v3 token sent by the frontend (field name kept for compatibility). */
    @JsonProperty("Google_token")
    private String googleToken;
}
