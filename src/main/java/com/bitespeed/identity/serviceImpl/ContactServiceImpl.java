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

    /**
     * Core method that identifies and unifies contacts based on email/phone number.
     *
     * Steps:
     *  1. Look for existing matches with the given email/phone.
     *  2. Collect all linked contacts (both primary + secondary chains).
     *  3. If no match exists, create a brand new primary contact.
     *  4. Otherwise, pick the oldest contact as the "true primary".
     *  5. Merge any other primaries into secondaries (to enforce a single primary).
     *  6. If the input email/phone is new, save it as a secondary under the primary.
     *  7. Build a clean response with unique emails, phones, and secondary IDs.
     */
    @Transactional
    public Map<String, Object> identifyContact(String email, String phoneNumber) {
        // Input sanity check: at least one identifier must be provided
        if ((email == null || email.isEmpty()) && (phoneNumber == null || phoneNumber.isEmpty())) {
            throw new IllegalArgumentException("Either email or phoneNumber must be provided");
        }

        // Step 1: Look for direct matches (same email or phone)
        List<Contact> matchedContacts = contactRepository.findByEmailOrPhone(email, phoneNumber);
        Set<Contact> allContacts = new HashSet<>(matchedContacts);

        // Step 2: Follow the chain of linked contacts to collect the entire "cluster"
        fetchAllLinkedContacts(allContacts);

        // Step 3: If no cluster exists, create a brand new primary contact
        if (allContacts.isEmpty()) {
            Contact primary = createContact(email, phoneNumber, LinkPrecedence.PRIMARY, null);
            return buildResponse(primary, Collections.emptyList());
        }

        // Step 4: Pick the oldest contact as the true primary
        Contact primary = allContacts.stream()
                .min(Comparator.comparing(Contact::getCreatedAt))
                .get();

        // Step 5: Ensure only one primary by demoting newer primaries to secondaries
        mergeOtherPrimaries(allContacts, primary);

        // Step 6: If the input email/phone is missing from the cluster, add it as a secondary
        if (!contactExists(allContacts, email, phoneNumber)) {
            Contact secondary = createContact(email, phoneNumber, LinkPrecedence.SECONDARY, primary);
            allContacts.add(secondary);
        }

        // Step 7: Gather all secondaries sorted by their creation date
        List<Contact> secondaries = allContacts.stream()
                .filter(c -> c.getLinkPrecedence() == LinkPrecedence.SECONDARY)
                .sorted(Comparator.comparing(Contact::getCreatedAt))
                .collect(Collectors.toList());

        // Step 8: Build and return the unified contact response
        return buildResponse(primary, secondaries);
    }

    /**
     * Recursively fetches all linked contacts in the cluster (both ways).
     * This ensures we never miss secondaries or other primaries that were connected.
     */
    private void fetchAllLinkedContacts(Set<Contact> contacts) {
        Set<Contact> newContacts;
        do {
            newContacts = contacts.stream()
                    .flatMap(c -> {
                        List<Contact> linked = new ArrayList<>();
                        if (c.getLinkPrecedence() == LinkPrecedence.PRIMARY) {
                            // Primary: pull in all its secondaries
                            linked.addAll(contactRepository.findByLinkedContact(c));
                        } else if (c.getLinkPrecedence() == LinkPrecedence.SECONDARY && c.getLinkedContact() != null) {
                            // Secondary: pull in its primary
                            linked.add(c.getLinkedContact());
                        }
                        return linked.stream();
                    })
                    .filter(c -> !contacts.contains(c)) // only new ones
                    .collect(Collectors.toSet());

            contacts.addAll(newContacts);
        } while (!newContacts.isEmpty()); // repeat until cluster is fully explored
    }

    /**
     * Ensures there is exactly one primary in the cluster.
     * Any other primaries are demoted to secondaries and their existing secondaries are reassigned.
     */
    private void mergeOtherPrimaries(Set<Contact> allContacts, Contact primary) {
        List<Contact> toSave = new ArrayList<>();
        for (Contact c : allContacts) {
            if (!c.equals(primary) && c.getLinkPrecedence() == LinkPrecedence.PRIMARY) {
                // Demote the duplicate primary
                c.setLinkPrecedence(LinkPrecedence.SECONDARY);
                c.setLinkedContact(primary);
                toSave.add(c);

                // Reassign its secondaries to point to the new true primary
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

    /**
     * Checks whether the input (email + phone) already exists in the cluster.
     */
    private boolean contactExists(Set<Contact> allContacts, String email, String phoneNumber) {
        return allContacts.stream().anyMatch(c ->
                Objects.equals(c.getEmail(), email) && Objects.equals(c.getPhoneNumber(), phoneNumber)
        );
    }

    /**
     * Creates and persists a new contact record.
     */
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

    /**
     * Builds the final response JSON structure.
     * Response contains:
     *  - primaryContactId
     *  - list of unique emails
     *  - list of unique phone numbers
     *  - list of secondary contact IDs
     */
    private Map<String, Object> buildResponse(Contact primary, List<Contact> secondaries) {
        Map<String, Object> response = new HashMap<>();
        response.put("primaryContactId", primary.getId());

        LinkedHashSet<String> emails = new LinkedHashSet<>();
        LinkedHashSet<String> phoneNumbers = new LinkedHashSet<>();

        // Always include primary first
        if (primary.getEmail() != null) emails.add(primary.getEmail());
        if (primary.getPhoneNumber() != null) phoneNumbers.add(primary.getPhoneNumber());

        // Add secondary info (skip duplicates of primary)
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
