// ContactServiceImpl.java
package com.bitespeed.identity.serviceImpl;
import java.util.stream.Collectors;
import com.bitespeed.identity.model.Contact;
import com.bitespeed.identity.model.LinkPrecedence;
import com.bitespeed.identity.repository.ContactRepository;
import org.springframework.stereotype.Service;
import com.bitespeed.identity.service.ContactService;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class ContactServiceImpl implements ContactService {

    private final ContactRepository contactRepository;

    public ContactServiceImpl(ContactRepository contactRepository) {
        this.contactRepository = contactRepository;
    }


    @Transactional
    public Map<String, Object> identifyContact(String email, String phoneNumber) {
        // Validate input
        if ((email == null || email.isEmpty()) && (phoneNumber == null || phoneNumber.isEmpty())) {
            throw new IllegalArgumentException("Either email or phoneNumber must be provided");
        }

        // Step 1: Fetch direct matches
        List<Contact> matchedContacts = contactRepository.findByEmailOrPhone(email, phoneNumber);
        Set<Contact> allContacts = new HashSet<>(matchedContacts);

        // Step 2: Recursively fetch all linked contacts
        fetchAllLinkedContacts(allContacts);

        // Step 3: If no contacts exist, create new primary
        if (allContacts.isEmpty()) {
            Contact primary = createContact(email, phoneNumber, LinkPrecedence.PRIMARY, null);
            return buildResponse(primary, Collections.emptyList());
        }

        // Step 4: Determine oldest contact as primary
        Contact primary = allContacts.stream()
                .min(Comparator.comparing(Contact::getCreatedAt))
                .get();

        // Step 5: Merge other primaries into secondaries and update their secondaries
        mergeOtherPrimaries(allContacts, primary);

        // Step 6: Create secondary if incoming info is new
        if (!contactExists(allContacts, email, phoneNumber)) {
            Contact secondary = createContact(email, phoneNumber, LinkPrecedence.SECONDARY, primary);
            allContacts.add(secondary);
        }

        // Step 7: Prepare sorted secondaries for response
        List<Contact> secondaries = allContacts.stream()
                .filter(c -> c.getLinkPrecedence() == LinkPrecedence.SECONDARY)
                .sorted(Comparator.comparing(Contact::getCreatedAt))
                .collect(Collectors.toList());

        // Step 8: Build response
        return buildResponse(primary, secondaries);
    }

    // Helper: recursively fetch all linked contacts
    private void fetchAllLinkedContacts(Set<Contact> contacts) {
        Set<Contact> newContacts;
        do {
            newContacts = contacts.stream()
                    .flatMap(c -> {
                        List<Contact> linked = new ArrayList<>();
                        if (c.getLinkPrecedence() == LinkPrecedence.PRIMARY) {
                            linked.addAll(contactRepository.findByLinkedContact(c));
                        } else if (c.getLinkPrecedence() == LinkPrecedence.SECONDARY && c.getLinkedContact() != null) {
                            linked.add(c.getLinkedContact());
                        }
                        return linked.stream();
                    })
                    .filter(c -> !contacts.contains(c))
                    .collect(Collectors.toSet());

            contacts.addAll(newContacts);
        } while (!newContacts.isEmpty());
    }

    // Helper: merge primaries into secondary and update their secondaries
    private void mergeOtherPrimaries(Set<Contact> allContacts, Contact primary) {
        List<Contact> toSave = new ArrayList<>();
        for (Contact c : allContacts) {
            if (!c.equals(primary) && c.getLinkPrecedence() == LinkPrecedence.PRIMARY) {
                // Demote to secondary
                c.setLinkPrecedence(LinkPrecedence.SECONDARY);
                c.setLinkedContact(primary);
                toSave.add(c);

                // Update its secondaries to point to new primary
                List<Contact> linkedSecondaries = contactRepository.findByLinkedContact(c);
                for (Contact s : linkedSecondaries) {
                    s.setLinkedContact(primary);
                    toSave.add(s);
                }
            }
        }
        if (!toSave.isEmpty()) {
            contactRepository.saveAll(toSave);
        }
    }

    // Helper: check if exact contact exists
    private boolean contactExists(Set<Contact> allContacts, String email, String phoneNumber) {
        return allContacts.stream().anyMatch(c ->
                Objects.equals(c.getEmail(), email) && Objects.equals(c.getPhoneNumber(), phoneNumber)
        );
    }

    // Helper: create and save contact
    private Contact createContact(String email, String phoneNumber, LinkPrecedence precedence, Contact linked) {
        Contact c = new Contact();
        c.setEmail(email);
        c.setPhoneNumber(phoneNumber);
        c.setLinkPrecedence(precedence);
        c.setLinkedContact(linked);
        c.setCreatedAt(LocalDateTime.now());
        c.setUpdatedAt(LocalDateTime.now());
        return contactRepository.save(c);
    }

    // Helper: build final response
    private Map<String, Object> buildResponse(Contact primary, List<Contact> secondaries) {
        Map<String, Object> response = new HashMap<>();
        response.put("primaryContactId", primary.getId());

        LinkedHashSet<String> emails = new LinkedHashSet<>();
        LinkedHashSet<String> phoneNumbers = new LinkedHashSet<>();

        // Primary info first
        if (primary.getEmail() != null) emails.add(primary.getEmail());
        if (primary.getPhoneNumber() != null) phoneNumbers.add(primary.getPhoneNumber());

        // Secondary info sorted by createdAt
        for (Contact c : secondaries) {
            if (c.getEmail() != null && !c.getEmail().equals(primary.getEmail())) {
                emails.add(c.getEmail());
            }
            if (c.getPhoneNumber() != null && !c.getPhoneNumber().equals(primary.getPhoneNumber())) {
                phoneNumbers.add(c.getPhoneNumber());
            }
        }

        response.put("emails", new ArrayList<>(emails));
        response.put("phoneNumbers", new ArrayList<>(phoneNumbers));
        response.put("secondaryContactIds", secondaries.stream()
                .map(Contact::getId)
                .collect(Collectors.toList()));

        return Map.of("contact", response);
    }
}

