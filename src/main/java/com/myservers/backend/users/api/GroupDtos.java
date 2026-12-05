package com.myservers.backend.users.api;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/** Payloads of the group administration API (v2). */
public final class GroupDtos {

    private GroupDtos() {
    }

    /**
     * A group with what it gives its members.
     *
     * @param members      active members
     * @param serverAccess members may see and buy servers (unless a server blocks the group)
     * @param shopAccess   members may see the shop (unless a product blocks the group)
     */
    public record GroupSummary(Long id, String name, String description, BigDecimal discountPercentage, boolean active,
                               long members, boolean serverAccess, boolean shopAccess, Date createdAt) {
    }

    /** Create or update. {@code active} null keeps the current state (true on create). */
    public record GroupInput(String name, String description, BigDecimal discountPercentage, Boolean active) {
    }

    /** Area access; a null field is left unchanged. */
    public record AccessRequest(Boolean servers, Boolean shop) {
    }

    /** The complete member list of a group (users not listed are removed). */
    public record MembersRequest(List<Integer> userIds) {
    }

    /** Current members of a group (deleted accounts left out). */
    public record MemberIds(Long groupId, List<Integer> userIds) {
    }

    public record MembersResult(int added, int removed, long members) {
    }

    /** The complete list of groups of a user (groups not listed are left). */
    public record UserGroupsRequest(List<Long> groupIds) {
    }

    public record UserGroups(Integer userId, List<Long> groupIds) {
    }
}
