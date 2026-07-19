# Backend 의존성 규칙

Backend는 단일 Gradle 모듈과 feature-first 패키지를 유지한다.

```text
com.jipbyul.api.<feature>
├── domain
├── application
│   ├── api
│   ├── service
│   └── port.out
└── adapter
    ├── in.web
    ├── in.scheduler
    └── out.jdbc|push
```

의존 방향은 `adapter → application → domain`이다.

공통 패키지는 다음 범위만 허용한다.

```text
common
├── ApiException.java
├── ErrorCode.java
├── Times.java
└── web
    ├── CorsConfig.java
    ├── ErrorResponse.java
    ├── GlobalExceptionHandler.java
    └── InternalAuthFilter.java
```

`common` 루트에는 여러 기능에서 공유하는 application 오류 의미와 업무 시각만 둔다. HTTP·Servlet·Spring Web 구성은 반드시 `common.web`에 둔다. 단순 편의를 위한 업무 helper는 `common`에 추가하지 않고 해당 feature의 domain/application에 둔다.

- `domain`: JDK와 같은 feature의 domain만 사용한다. Spring, Jakarta, Jackson, JDBC, HTTP DTO를 사용하지 않는다.
- `application`: domain과 `port.out`을 사용한다. `@Service`, `@Transactional`은 허용하지만 Spring Web/JDBC, SQL, `ResultSet`, adapter에는 의존하지 않는다.
- `adapter.in`: HTTP·scheduler 입력을 application command로 변환하고 application API만 호출한다.
- `adapter.out`: SQL, DB mapping, FCM/WebPush 같은 외부 SDK를 캡슐화하고 application port를 구현한다.
- 기능 간 호출은 상대 feature의 `application.api` 또는 순수 domain 타입만 사용한다.
- HTTP 공통 설정과 에러 변환은 `common.web`에 두며 domain/application/outbound adapter에서 참조하지 않는다.
- 외부로 반환하는 순수 조회 record는 별도 domain aggregate가 필요하지 않으면 feature의 `application.api` read model로 둔다.
- 단일 CRUD Controller에 1:1 inbound interface를 강제하지 않는다. 호출자가 둘 이상이거나 안정된 교차 기능 경계가 필요한 경우에만 inbound API를 만든다.
- 단순 조회에 aggregate를 강제하지 않는다. application read model과 query repository를 사용할 수 있다.
- DB port는 테이블별이 아니라 업무 capability별로 정의한다.

`ArchitectureDependencyTest`는 다음을 자동 검증한다.

- domain의 framework, common, application, adapter, DTO 의존 금지
- application의 adapter, DTO, Spring Web/JDBC, Jackson 의존 금지
- inbound adapter의 outbound adapter 직접 호출 금지
- outbound adapter의 inbound/Web 인프라 의존 금지
- production feature package 간 순환 의존 금지
