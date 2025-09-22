package com.bitespeed.identity.repository;

import com.bitespeed.identity.model.Contact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ContactRepository extends JpaRepository<Contact, Long> {

    // Find contacts by email or phone (null-safe)
    @Query("SELECT c FROM Contact c WHERE (:email IS NOT NULL AND c.email = :email) " +
            "OR (:phone IS NOT NULL AND c.phoneNumber = :phone)")
    List<Contact> findByEmailOrPhone(@Param("email") String email, @Param("phone") String phone);

    // Find secondaries linked to a primary contact
    List<Contact> findByLinkedContact(Contact linkedContact);
}
