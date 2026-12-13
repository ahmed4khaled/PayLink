package com.paylink.paylink;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.paylink.fraud.api.FraudPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
		"spring.flyway.enabled=false",
		"spring.data.jpa.repositories.enabled=false",
		"spring.autoconfigure.exclude=org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration"
})
@AutoConfigureMockMvc
class PaylinkApplicationTests {

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private FraudPort fraud;

	@Test
	void contextLoads() {
	}

	@Test
	void servesOpenApiAndSwaggerUi() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.openapi").isString());
		mvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk());
	}

}
