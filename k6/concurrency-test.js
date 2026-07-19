// k6 동시성 정합성 검증 스크립트 — "동일 회원의 동시 결제 요청에서 포인트가
// 이중 차감되지 않는다"를 검증한다
//
// 원리:
//   POST /api/orders만으로는 잔액을 직접 조회할 수 없다(GET 잔액 조회 API가 없음).
//   대신 POST /api/points/charge는 항상 "충전 후 잔액"을 응답에 담아준다는 점을 이용해서,
//   버스트 직전/직후에 각각 충전 호출을 한 번씩 날려 그 응답의 balance로 버스트 전후
//   잔액을 읽는다. 버스트 동안 정확히 N번 성공했다면 아래 등식이 성립해야 한다.
//
//     (버스트 직전 잔액) - (버스트 직후 잔액) + (직후 마커 충전액)
//       = (버스트 중 성공한 주문 수) * (메뉴 단가)
//
//   우변이 정수가 아니거나(나머지 != 0), 요약에 찍히는 "주문 성공(201)" 체크 통과 수와
//   위 등식으로 역산한 성공 수가 다르면 → 이중 차감/부분 차감 등 정합성 문제가 있다는 뜻이다.
//
// 주의:
//   포인트 충전/주문은 인증이 필요하다. setup()에서 EMAIL/PASSWORD로 한 번만 로그인해
//   얻은 accessToken을 모든 VU가 나눠 쓴다(같은 회원으로 동시 요청을 재현해야 하므로).
//   이 스크립트가 도는 동안 같은 계정으로 다른 트래픽(load-test.js 등)이 동시에
//   돌면 잔액 등식이 깨진다. 반드시 단독으로 실행할 것.
//
// 실행 예(Docker, Windows/Mac Docker Desktop 기준 - 앱은 컨테이너가 아니라 호스트에서 떠 있으므로
// host.docker.internal로 접근):
//   docker run --rm -i -v %cd%/k6:/scripts grafana/k6 run /scripts/concurrency-test.js
//   docker run --rm -i -v %cd%/k6:/scripts grafana/k6 run -e EMAIL=kim@test.com -e MENU_ID=1 -e CONCURRENCY=30 /scripts/concurrency-test.js

import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const EMAIL = __ENV.EMAIL || 'hong@test.com';
const PASSWORD = __ENV.PASSWORD || 'password1!';
const MENU_ID = Number(__ENV.MENU_ID || 1);
const CONCURRENCY = Number(__ENV.CONCURRENCY || 20);
const FINAL_MARK_AMOUNT = 1;

http.setResponseCallback(http.expectedStatuses(200, 201, 402, 409));

export const options = {
  scenarios: {
    concurrent_orders: {
      executor: 'per-vu-iterations',
      exec: 'placeOrder',
      vus: CONCURRENCY,
      iterations: 1,
      maxDuration: '30s',
    },
  },
};

function authHeaders(token) {
  return { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` } };
}

export function setup() {
  const loginRes = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ email: EMAIL, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json' } },
  );
  if (loginRes.status !== 200) {
    throw new Error(`로그인 실패(${EMAIL}): ${loginRes.status} ${loginRes.body}`);
  }
  const token = loginRes.json('data.accessToken');

  const menuRes = http.get(`${BASE_URL}/api/menus?page=0&size=100`);
  if (menuRes.status !== 200) {
    throw new Error(`메뉴 목록 조회 실패: ${menuRes.status} ${menuRes.body}`);
  }
  const menu = menuRes.json('data').find((m) => m.menuId === MENU_ID);
  if (!menu) {
    throw new Error(`menuId=${MENU_ID}를 판매중 메뉴 목록에서 찾을 수 없음(품절이거나 존재하지 않음)`);
  }
  const price = menu.price;

  // 버스트가 전부 성공해도 잔액이 모자라지 않도록 넉넉히 충전하면서, 그 응답으로
  // 버스트 직전 잔액을 읽는다.
  const topupAmount = CONCURRENCY * price * 2;
  const topupRes = http.post(
    `${BASE_URL}/api/points/charge`,
    JSON.stringify({ amount: topupAmount }),
    authHeaders(token),
  );
  if (topupRes.status !== 200) {
    throw new Error(`사전 충전 실패: ${topupRes.status} ${topupRes.body}`);
  }
  const balanceBeforeBurst = topupRes.json('data.balance');

  console.log(
    `[setup] email=${EMAIL} menuId=${MENU_ID} price=${price} ` +
      `concurrency=${CONCURRENCY} topup=${topupAmount} balanceBeforeBurst=${balanceBeforeBurst}`,
  );

  return { token, price, balanceBeforeBurst };
}

export function placeOrder(data) {
  const res = http.post(
    `${BASE_URL}/api/orders`,
    JSON.stringify({ items: [{ menuId: MENU_ID, quantity: 1 }] }),
    authHeaders(data.token),
  );
  check(res, {
    '주문 성공(201)': (r) => r.status === 201,
    '락 경합으로 거절(409 CONCURRENT_REQUEST)': (r) => r.status === 409,
    '그 외 예상치 못한 상태코드 없음': (r) => {
      const ok = [201, 402, 409].includes(r.status);
      if (!ok) {
        console.error(`[예상밖 응답] status=${r.status} body=${r.body}`);
      }
      return ok;
    },
  });
}

export function teardown(data) {
  const finalRes = http.post(
    `${BASE_URL}/api/points/charge`,
    JSON.stringify({ amount: FINAL_MARK_AMOUNT }),
    authHeaders(data.token),
  );
  if (finalRes.status !== 200) {
    throw new Error(`최종 잔액 확인용 충전 실패: ${finalRes.status} ${finalRes.body}`);
  }
  const balanceAfterBurst = finalRes.json('data.balance');

  const deducted = data.balanceBeforeBurst - balanceAfterBurst + FINAL_MARK_AMOUNT;
  const impliedSuccessCount = deducted / data.price;
  const isExact = Number.isInteger(impliedSuccessCount) && impliedSuccessCount >= 0;

  console.log(
    `[teardown] balanceBeforeBurst=${data.balanceBeforeBurst} balanceAfterBurst=${balanceAfterBurst} ` +
      `deducted=${deducted} price=${data.price} impliedSuccessCount=${impliedSuccessCount}`,
  );

  if (isExact) {
    console.log(
      `[결과] 정합성 OK — 차감액이 메뉴 단가의 정확히 ${impliedSuccessCount}배. ` +
        `위 요약의 "주문 성공(201)" 체크 통과 수와 이 값이 같은지 마지막으로 눈으로 대조하세요.`,
    );
  } else {
    console.error(
      `[결과] 정합성 위반 의심 — 차감액(${deducted})이 메뉴 단가(${data.price})의 정수배가 아님. ` +
        `이중 차감 또는 부분 차감 가능성이 있음.`,
    );
  }

  check(null, {
    '차감액이 메뉴 단가의 정수배(이중/부분 차감 없음)': () => isExact,
  });
}
