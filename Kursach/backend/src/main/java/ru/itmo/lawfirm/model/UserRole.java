package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

@Entity
@Table(name = "user_roles")
@IdClass(UserRole.Key.class)
public class UserRole {
    @Id
    public Integer userId;
    @Id
    public Integer roleId;

    public static class Key implements java.io.Serializable {
        public Integer userId;
        public Integer roleId;

        public Key() {
        }

        public Key(Integer userId, Integer roleId) {
            this.userId = userId;
            this.roleId = roleId;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key k && java.util.Objects.equals(userId, k.userId) && java.util.Objects.equals(roleId, k.roleId);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(userId, roleId);
        }
    }
}
