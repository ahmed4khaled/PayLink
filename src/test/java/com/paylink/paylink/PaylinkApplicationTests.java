package com.paylink.paylink;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.List;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.notifications.application.NotificationTransactions;
import com.paylink.paylink.payments.application.PaymentInquiryService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest
@AutoConfigureMockMvc
class PaylinkApplicationTests {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

	@DynamicPropertySource
	static void databaseProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private PaymentInquiryService inquiryService;

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	void proposedMockProvidersAreAbsentByDefault() throws Exception {
		Assertions.assertEquals(List.of("ElectroCo"), applicationContext.getBeansOfType(BillerAdapter.class)
				.values().stream().map(BillerAdapter::code).toList());
		Assertions.assertFalse(applicationContext.containsBean("topUpNetCallbackController"));
		Assertions.assertTrue(applicationContext.getBeansOfType(
				com.paylink.paylink.integration.api.AuthenticatedCallbackPort.class).isEmpty());
		mvc.perform(post("/api/v1/callbacks/topupnet").contentType("application/json").content("{}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void contextLoads() {
		Assertions.assertNotNull(inquiryService);
		Assertions.assertTrue(applicationContext.getBeansOfType(UserDetailsService.class).isEmpty(),
				"No generated in-memory credentials or default user authentication may be configured");
	}

	@Test
	void paymentInquiryAndNotificationsShareExactlyOneApplicationClock() {
		Assertions.assertNotNull(applicationContext.getBean(NotificationTransactions.class));
		Assertions.assertEquals(1, applicationContext.getBeansOfType(Clock.class).size());
	}

	@Test
	void servesOpenApiAndSwaggerUi() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.openapi").isString())
				.andExpect(jsonPath("$.paths['/api/v1/payments'].post.security[0].bearerAuth").isArray())
				.andExpect(jsonPath("$.paths['/api/v1/support/payments/{reference}/history']").exists())
				.andExpect(jsonPath("$.paths['/api/v1/callbacks/topupnet']").doesNotExist());
		mvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk());
	}

	@Test
	void catalogDiscoveryRequiresTrustedBearerSession() throws Exception {
		mvc.perform(get("/api/v1/catalog/billers"))
				.andExpect(status().isUnauthorized());
	}

}
