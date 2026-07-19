package org.zerock.coffeeorder.auth;

import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import tools.jackson.databind.ObjectMapper;

/**
 * 회원가입 -> 로그인 -> JWT로 보호된 API 호출까지 이어지는 인증 흐름을 MockMvc로 검증한다.
 * 로컬 MySQL/Redis(local 프로필)에 실제로 접속해 동작하므로, 테스트용 인프라가 떠 있는
 * 상태에서만 통과한다(OrderConcurrencyTest, PopularMenuConsistencyTest와 동일한 전제).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AuthenticationFlowTest {

    private static final String PASSWORD = "password1!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void 회원가입에_성공하고_같은_이메일로_재가입하면_거절된다() throws Exception {
        String email = uniqueEmail();
        String signupBody = objectMapper.writeValueAsString(new SignupPayload("테스터", email, PASSWORD));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.email").value(email));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    void 동시에_같은_이메일로_여러_번_가입해도_한_번만_성공하고_나머지는_409로_거절된다() throws Exception {
        int threadCount = 20;
        String email = uniqueEmail();
        String signupBody = objectMapper.writeValueAsString(new SignupPayload("테스터", email, PASSWORD));

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Callable<Integer>> tasks = IntStream.range(0, threadCount)
                .<Callable<Integer>>mapToObj(i -> () -> {
                    readyLatch.countDown();
                    startLatch.await();
                    return mockMvc.perform(post("/api/auth/signup")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(signupBody))
                            .andReturn().getResponse().getStatus();
                })
                .collect(Collectors.toList());

        List<Future<Integer>> futures = tasks.stream().map(executor::submit).collect(Collectors.toList());
        readyLatch.await(); // 모든 스레드가 대기 상태가 될 때까지 기다렸다가
        startLatch.countDown(); // 한 번에 동시에 출발시킨다.

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(10, TimeUnit.SECONDS));
        }
        executor.shutdown();

        long successCount = statuses.stream().filter(status -> status == 201).count();
        long conflictCount = statuses.stream().filter(status -> status == 409).count();
        long otherCount = statuses.size() - successCount - conflictCount;

        assertEquals(1, successCount, "동시 가입 요청 중 정확히 1건만 성공해야 한다.");
        assertEquals(threadCount - 1, conflictCount, "나머지는 모두 409 DUPLICATE_EMAIL로 거절되어야 한다.");
        assertEquals(0, otherCount, "500 등 예기치 못한 상태 코드가 없어야 한다. statuses=" + statuses);
    }

    @Test
    void 로그인은_비밀번호가_틀리면_거절되고_맞으면_토큰을_발급한다() throws Exception {
        String email = uniqueEmail();
        signup(email);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginPayload(email, "wrong-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginPayload(email, PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken", notNullValue()))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"));
    }

    @Test
    void 토큰_없이_보호된_API를_호출하면_401이고_토큰이_있으면_본인_계정으로_처리된다() throws Exception {
        String email = uniqueEmail();
        signup(email);
        String accessToken = login(email);

        mockMvc.perform(post("/api/points/charge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChargePayload(10_000L))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(post("/api/points/charge")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChargePayload(10_000L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(10_000));
    }

    private void signup(String email) throws Exception {
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SignupPayload("테스터", email, PASSWORD))))
                .andExpect(status().isCreated());
    }

    private String login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginPayload(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();
    }

    private String uniqueEmail() {
        return "auth-test-" + UUID.randomUUID() + "@test.com";
    }

    private record SignupPayload(String name, String email, String password) {
    }

    private record LoginPayload(String email, String password) {
    }

    private record ChargePayload(Long amount) {
    }
}
