package com.capstone.fridgerecipe;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;

@Transactional
abstract class AccountTestSupport {
	@Autowired MockMvc mvc;
	@Autowired ObjectMapper json;
	String authorization;

	@BeforeEach
	void signInTestUser() throws Exception {
		authorization = signup("testuser");
	}

	String signup(String id) throws Exception {
		var body = Map.of("id", id, "password", "test-password", "name", id);
		String response = mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(body))).andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		return "Bearer " + json.readTree(response).required("token").asText();
	}
}
