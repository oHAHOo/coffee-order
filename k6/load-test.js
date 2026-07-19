// k6 순수 처리량/DB 부하 측정 스크립트
//
// 실행 예(Docker, Windows/Mac Docker Desktop 기준 - 앱은 컨테이너가 아니라 호스트에서 떠 있으므로
// host.docker.internal로 접근):
//   docker run --rm -i -v %cd%/k6:/scripts grafana/k6 run /scripts/load-test.js
//   docker run --rm -i -v %cd%/k6:/scripts grafana/k6 run -e TARGET_VUS=20 -e DURATION=1m /scripts/load-test.js
//
// 전제:
//   - 애플리케이션이 로컬(기본 8080)에서 기동 중이고 MySQL/Redis/Kafka가 떠 있어야 함
//   - data.sql 시드 기준 이메일 hong@test.com/kim@test.com(비밀번호 모두 password1!), 판매중 menuId=1,2,3,4 사용
//   - 포인트 충전/주문은 인증이 필요하므로, setup()에서 EMAILS 각각으로 로그인해 얻은
//     accessToken을 VU들이 나눠 쓴다. 시드 회원이 2명뿐이라 orders 시나리오는 로그인 계정당
//     Redis 락(lock:point:{memberId}) 경합이 커서 409 CONCURRENT_REQUEST 비율이 자연스럽게
//     높게 나온다. 이는 버그가 아니라 설계된 동작이다. 락 경합을 줄이고 "순수 DB 쓰기 처리량"에
//     더 집중하고 싶다면 data.sql에 회원(+비밀번호)을 추가하고 EMAILS 환경변수로 넘기면 된다.

import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const TARGET_VUS = Number(__ENV.TARGET_VUS || 10);
const DURATION = __ENV.DURATION || '30s';

const EMAILS = (__ENV.EMAILS || 'hong@test.com,kim@test.com').split(',');
const PASSWORD = __ENV.PASSWORD || 'password1!';

function randomItem(arr) {
  return arr[Math.floor(Math.random() * arr.length)];
}

function randomIntBetween(min, max) {
  return Math.floor(Math.random() * (max - min + 1)) + min;
}

// 판매중 메뉴 목록을 4개까지 넣어둠(data.sql 기준). ON_SALE만 사용해야 409 MENU_SOLD_OUT을
// "정상" 부하가 아닌 노이즈로 만나지 않는다.
const ON_SALE_MENU_IDS = (__ENV.MENU_IDS || '1,2,3,4').split(',').map(Number);

// 4개 API 각각을 별도 시나리오로 분리 - 엔드포인트별 처리량/응답시간을 k6 요약에서
// scenario 태그로 따로 확인할 수 있다. 비중은 실제 트래픽 패턴을 가정한 값(조회 > 쓰기).
export const options = {
  scenarios: {
    browse_menus: {
      executor: 'ramping-vus',
      exec: 'browseMenus',
      startVUs: 0,
      stages: [
        { duration: '10s', target: TARGET_VUS },
        { duration: DURATION, target: TARGET_VUS },
        { duration: '10s', target: 0 },
      ],
    },
    view_popular: {
      executor: 'ramping-vus',
      exec: 'viewPopular',
      startVUs: 0,
      stages: [
        { duration: '10s', target: Math.max(1, Math.floor(TARGET_VUS / 4)) },
        { duration: DURATION, target: Math.max(1, Math.floor(TARGET_VUS / 4)) },
        { duration: '10s', target: 0 },
      ],
    },
    charge_points: {
      executor: 'ramping-vus',
      exec: 'chargePoints',
      startVUs: 0,
      stages: [
        { duration: '10s', target: Math.max(1, Math.floor(TARGET_VUS / 2)) },
        { duration: DURATION, target: Math.max(1, Math.floor(TARGET_VUS / 2)) },
        { duration: '10s', target: 0 },
      ],
    },
    place_orders: {
      executor: 'ramping-vus',
      exec: 'placeOrders',
      startVUs: 0,
      stages: [
        { duration: '10s', target: Math.max(1, Math.floor(TARGET_VUS / 2)) },
        { duration: DURATION, target: Math.max(1, Math.floor(TARGET_VUS / 2)) },
        { duration: '10s', target: 0 },
      ],
    },
  },
  thresholds: {
    'http_req_duration{scenario:browse_menus}': ['p(95)<500'],
    'http_req_duration{scenario:view_popular}': ['p(95)<500'],
  },
};

// orders 엔드포인트는 402(잔액부족)/409(락 경합)를 "정상 응답"으로 취급해야 http_req_failed가
// 왜곡되지 않는다. charge/menus는 2xx만 성공으로 본다.
http.setResponseCallback(http.expectedStatuses(200, 201, 402, 409));

// EMAILS 각각으로 로그인해 accessToken 목록을 만든다. 모든 시나리오가 공유하는 setup()이라,
// 인증이 필요 없는 browseMenus/viewPopular도 같은 data 객체를 받지만 사용하지 않는다.
export function setup() {
  const tokens = EMAILS.map((email) => {
    const res = http.post(
      `${BASE_URL}/api/auth/login`,
      JSON.stringify({ email, password: PASSWORD }),
      { headers: { 'Content-Type': 'application/json' } },
    );
    if (res.status !== 200) {
      throw new Error(`로그인 실패(${email}): ${res.status} ${res.body}`);
    }
    return res.json('data.accessToken');
  });
  return { tokens };
}

export function browseMenus() {
  const page = randomIntBetween(0, 2);
  const res = http.get(`${BASE_URL}/api/menus?page=${page}&size=20`);
  check(res, { 'menus 200': (r) => r.status === 200 });
  sleep(randomIntBetween(1, 3));
}

export function viewPopular() {
  const res = http.get(`${BASE_URL}/api/menus/popular`);
  check(res, { 'popular 200': (r) => r.status === 200 });
  sleep(randomIntBetween(1, 3));
}

export function chargePoints(data) {
  const token = randomItem(data.tokens);
  const amount = randomIntBetween(1000, 20000);
  const res = http.post(
    `${BASE_URL}/api/points/charge`,
    JSON.stringify({ amount }),
    { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` } },
  );
  check(res, { 'charge 200': (r) => r.status === 200 });
  sleep(randomIntBetween(1, 3));
}

export function placeOrders(data) {
  const token = randomItem(data.tokens);
  const menuId = randomItem(ON_SALE_MENU_IDS);
  const res = http.post(
    `${BASE_URL}/api/orders`,
    JSON.stringify({ items: [{ menuId, quantity: 1 }] }),
    { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` } },
  );
  check(res, {
    'order 성공(201)': (r) => r.status === 201,
    'order 잔액부족(402)': (r) => r.status === 402,
    'order 락경합(409)': (r) => r.status === 409,
    'order 201/402/409 중 하나': (r) => [201, 402, 409].includes(r.status),
  });
  sleep(randomIntBetween(1, 3));
}
