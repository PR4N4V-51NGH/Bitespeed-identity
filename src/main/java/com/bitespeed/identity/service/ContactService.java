// ContactService.java
package com.bitespeed.identity.service;

import java.util.Map;

public interface ContactService {
    Map<String, Object> identifyContact(String email, String phoneNumber);
}
