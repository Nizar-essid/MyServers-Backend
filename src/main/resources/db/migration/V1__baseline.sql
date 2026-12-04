-- Baseline: the schema of the deployed version (backend main 1dcc326), as Hibernate created it with
-- ddl-auto=update (MySQL 8 dialect, Spring Boot naming). Generated from the entities, not written by hand.
--
-- An existing database is not touched by this script: with spring.flyway.baseline-on-migrate it is
-- recorded as version 1 and only the later migrations run. A new, empty database is created from it.
-- The hand-written scripts that preceded Flyway are kept in db/legacy for reference; they never ran
-- automatically and are not part of the migration history.

    create table applications (
        is_active bit not null,
        is_popular bit not null,
        rating float(53) not null,
        created_at datetime(6),
        download_count bigint not null,
        id bigint not null auto_increment,
        updated_at datetime(6),
        download_url varchar(550) not null,
        description TEXT,
        icon varchar(255) not null,
        name varchar(255) not null,
        size varchar(255) not null,
        version varchar(255) not null,
        category enum ('GAMING','PRODUCTIVITY','SECURITY','SOCIAL_MEDIA','STREAMING') not null,
        primary key (id)
    ) engine=InnoDB;

    create table balance_change_history (
        admin_id integer,
        amount float(53) not null,
        is_active bit not null,
        new_balance float(53) not null,
        previous_balance float(53) not null,
        user_id integer not null,
        change_date datetime(6) not null,
        id bigint not null auto_increment,
        cancellation_reason TEXT,
        description TEXT,
        change_type enum ('ADD','SET') not null,
        payment_status enum ('CANCELLED','PAID','UNPAID') not null,
        primary key (id)
    ) engine=InnoDB;

    create table categories (
        created_by_id_user integer,
        is_active bit not null,
        sort_order integer,
        updated_by_id_user integer,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        parent_id bigint,
        description TEXT,
        name varchar(255) not null,
        type enum ('SERVER','SHOP') not null,
        primary key (id)
    ) engine=InnoDB;

    create table code (
        added_by_id_user integer,
        cost float(23),
        price float(23),
        subscription_duration integer not null,
        updated_by_id_user integer,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        origin_server_id bigint,
        purchased_on datetime(6),
        code_value varchar(255),
        state enum ('AVAILABLE','DELETED','PURCHASED','REQUESTED'),
        primary key (id)
    ) engine=InnoDB;

    create table group_prices (
        created_by_id integer,
        duration_days integer not null,
        is_active bit not null,
        price float(53) not null,
        updated_by_id integer,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        server_id bigint not null,
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table group_server_discounts (
        created_by_id integer,
        discount_percentage float(53) not null,
        is_active bit not null,
        updated_by_id integer,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        server_id bigint not null,
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table notification_recipients (
        is_read bit not null,
        user_id integer not null,
        clicked_at datetime(6),
        id bigint not null auto_increment,
        notification_id bigint not null,
        read_at datetime(6),
        received_at datetime(6) not null,
        clicked_link varchar(255),
        primary key (id)
    ) engine=InnoDB;

    create table notification_user_groups (
        notification_id bigint not null,
        user_group_id bigint
    ) engine=InnoDB;

    create table notification_users (
        user_id integer not null,
        notification_id bigint not null,
        primary key (user_id, notification_id)
    ) engine=InnoDB;

    create table notifications (
        created_by integer,
        created_at datetime(6) not null,
        expires_at datetime(6) not null,
        id bigint not null auto_increment,
        content TEXT not null,
        link varchar(255),
        title varchar(255) not null,
        display_type enum ('DROPDOWN_NOTIFICATION','LOGIN_NOTIFICATION') not null,
        target_type enum ('ALL_USERS','SPECIFIC_USERS','SPECIFIC_USER_GROUPS') not null,
        type enum ('APPLICATION_ADDED','APPLICATION_UPDATED','BALANCE_INCREASED','CODE_PURCHASED','MANUAL_NOTIFICATION','REQUEST_APPROVED','REQUEST_REJECTED','SERVER_CREATED','SERVER_UPDATED','SYSTEM_ANNOUNCEMENT') not null,
        primary key (id)
    ) engine=InnoDB;

    create table on_demand_requests (
        duration_months integer not null,
        price float(23) not null,
        price_after_discount float(23),
        processed_by integer,
        user_id integer,
        id bigint not null auto_increment,
        processed_date datetime(6),
        request_date datetime(6),
        server_id bigint,
        admin_notes varchar(255),
        device_key varchar(255) not null,
        mac_address varchar(255) not null,
        status enum ('APPROVED','CANCELLED','PENDING','REJECTED'),
        primary key (id)
    ) engine=InnoDB;

    create table product_access_group_users (
        user_id integer not null,
        date_creation datetime(6) not null,
        group_id bigint not null,
        id bigint not null auto_increment,
        primary key (id)
    ) engine=InnoDB;

    create table product_access_groups (
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        product_id bigint not null,
        name varchar(255) not null,
        primary key (id)
    ) engine=InnoDB;

    create table product_group_access_restrictions (
        is_blocked bit not null,
        date_creation datetime(6),
        id bigint not null auto_increment,
        latest_update datetime(6),
        product_id bigint not null,
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table products (
        created_by_id integer,
        is_active bit not null,
        is_available bit not null,
        price float(53) not null,
        updated_by_id integer,
        category_id bigint,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        description TEXT,
        image varchar(255) not null,
        name varchar(255) not null,
        primary key (id)
    ) engine=InnoDB;

    create table quote_requests (
        processed_by_id integer,
        user_id integer,
        date_creation datetime(6) not null,
        date_processed datetime(6),
        id bigint not null auto_increment,
        product_id bigint not null,
        admin_notes TEXT,
        contact_email varchar(255) not null,
        contact_name varchar(255) not null,
        contact_phone varchar(255),
        message TEXT,
        status enum ('CANCELLED','COMPLETED','IN_PROGRESS','PENDING') not null,
        primary key (id)
    ) engine=InnoDB;

    create table server_access (
        has_access bit not null,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table server_group_access_restrictions (
        is_blocked bit not null,
        date_creation datetime(6),
        id bigint not null auto_increment,
        latest_update datetime(6),
        server_id bigint not null,
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table servers (
        active bit,
        added_by_id_user integer,
        duration_months integer,
        price float(53),
        state bit not null,
        updated_by_id_user integer,
        category_id bigint,
        date_creation datetime(6),
        id bigint not null auto_increment,
        description varchar(255),
        logo varchar(255),
        name_serv varchar(255),
        server_type enum ('CODE_BASED','ONDEMAND'),
        primary key (id)
    ) engine=InnoDB;

    create table shop_access (
        has_access bit not null,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table subscriptions (
        discount_percentage float(53),
        price_after_discount float(53),
        purchaser_id_user integer,
        date_creation datetime(6),
        date_latest_update datetime(6),
        id_subscription bigint not null,
        related_code_id bigint,
        verification_code varchar(255) not null,
        state enum ('CANCELED','COMPLETED','INPROCESS'),
        primary key (id_subscription)
    ) engine=InnoDB;

    create table subscriptions_seq (
        next_val bigint
    ) engine=InnoDB;

    insert into subscriptions_seq values ( 1 );

    create table user_balances (
        balance float(53) not null,
        is_active bit not null,
        total_deposited float(53) not null,
        total_spent float(53) not null,
        user_id integer not null,
        id bigint not null auto_increment,
        last_updated datetime(6) not null,
        primary key (id)
    ) engine=InnoDB;

    create table user_group_assignments (
        assigned_by_id integer,
        is_active bit not null,
        user_id integer not null,
        assigned_date datetime(6) not null,
        id bigint not null auto_increment,
        user_group_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table user_groups (
        created_by_id integer,
        discount_percentage float(53),
        is_active bit not null,
        updated_by_id integer,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        description varchar(255),
        name varchar(255) not null,
        primary key (id)
    ) engine=InnoDB;

    create table user_prices (
        created_by_id integer,
        duration_days integer not null,
        is_active bit not null,
        price float(53) not null,
        updated_by_id integer,
        user_id integer not null,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        server_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table user_server_discounts (
        created_by_id integer,
        discount_percentage float(53) not null,
        is_active bit not null,
        updated_by_id integer,
        user_id integer not null,
        date_creation datetime(6) not null,
        id bigint not null auto_increment,
        latest_update datetime(6),
        server_id bigint not null,
        primary key (id)
    ) engine=InnoDB;

    create table users (
        balance float(23) not null,
        id integer not null,
        mfa_enabled bit not null,
        state bit not null,
        telephone integer not null,
        date_creation datetime(6),
        date_latest_update datetime(6),
        dtype varchar(31) not null,
        email varchar(255),
        firstname varchar(255),
        lastname varchar(255),
        password varchar(255),
        password_reset_token varchar(255),
        secret varchar(255),
        verification_code varchar(255),
        role enum ('ADMIN','USER'),
        primary key (id)
    ) engine=InnoDB;

    create table users_seq (
        next_val bigint
    ) engine=InnoDB;

    insert into users_seq values ( 1 );

    alter table applications 
       add constraint UKghs1q6xciwjy5iijm3w1474r1 unique (name);

    alter table product_group_access_restrictions 
       add constraint UK17101aecjugkifpf8drmtga8f unique (product_id, user_group_id);

    alter table server_access 
       add constraint UKqos6gibg4uyuy0la0gw1tjir6 unique (user_group_id);

    alter table server_group_access_restrictions 
       add constraint UKqptj51di4qr1wdewy2w5iavao unique (server_id, user_group_id);

    alter table shop_access 
       add constraint UK94dxlhos6tnturyyoduqjq1mr unique (user_group_id);

    alter table user_balances 
       add constraint UKr9m9qnxpfubjq8i7p5deid3yt unique (user_id);

    alter table user_groups 
       add constraint UKeg8568m4xp44f9n0gi07l9afa unique (name);

    alter table balance_change_history 
       add constraint FKtmre3ovqe6frvpng92p709b21 
       foreign key (admin_id) 
       references users (id);

    alter table balance_change_history 
       add constraint FKo9nou7lxrq5rpbwes1lvjbi04 
       foreign key (user_id) 
       references users (id);

    alter table categories 
       add constraint FKkekja6gsqaief3k6m9wf7deoe 
       foreign key (created_by_id_user) 
       references users (id);

    alter table categories 
       add constraint FKsaok720gsu4u2wrgbk10b5n8d 
       foreign key (parent_id) 
       references categories (id);

    alter table categories 
       add constraint FKa7orm8adme1hgkogod61xtlvw 
       foreign key (updated_by_id_user) 
       references users (id);

    alter table code 
       add constraint FKont2sm2ipj6cqasytqmybv0c 
       foreign key (added_by_id_user) 
       references users (id);

    alter table code 
       add constraint FK693ysljy569jcnjp024x3u3uf 
       foreign key (origin_server_id) 
       references servers (id);

    alter table code 
       add constraint FK95q0o7gj2vk6ha2mv8drywhqk 
       foreign key (updated_by_id_user) 
       references users (id);

    alter table group_prices 
       add constraint FK7nc7wbym8rsfdkgfbfdyu5kft 
       foreign key (created_by_id) 
       references users (id);

    alter table group_prices 
       add constraint FK7pxkehgyhgvy7dk0xy9op936a 
       foreign key (server_id) 
       references servers (id);

    alter table group_prices 
       add constraint FKclolm0akqu72qq9d07k53hf4o 
       foreign key (updated_by_id) 
       references users (id);

    alter table group_prices 
       add constraint FK8leamkd000581jkbhqqwjaq05 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table group_server_discounts 
       add constraint FKitvo7vtju0v5ocgi9gun9lvl7 
       foreign key (created_by_id) 
       references users (id);

    alter table group_server_discounts 
       add constraint FK69u93118nqfdsk71974o52o5i 
       foreign key (server_id) 
       references servers (id);

    alter table group_server_discounts 
       add constraint FK5qa1w4d8p3b9536yh5wqeglbh 
       foreign key (updated_by_id) 
       references users (id);

    alter table group_server_discounts 
       add constraint FKng34dnajsktnc7xxow31qsylg 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table notification_recipients 
       add constraint FKiuf5qgbttjq6ry57u1dni7qn4 
       foreign key (notification_id) 
       references notifications (id);

    alter table notification_recipients 
       add constraint FKce9mdpy7u99n8tn3s2iflds4t 
       foreign key (user_id) 
       references users (id);

    alter table notification_user_groups 
       add constraint FKhmr03bn7ubbs89oc5dwyw8t1 
       foreign key (notification_id) 
       references notifications (id);

    alter table notification_users 
       add constraint FK2t7gew0g9cmcmtimfjvh4h85j 
       foreign key (user_id) 
       references users (id);

    alter table notification_users 
       add constraint FKg8k54m3hj2oj4cal9ekcd6cuo 
       foreign key (notification_id) 
       references notifications (id);

    alter table notifications 
       add constraint FKn22rn1rf9urqnq9uaxhslbj3y 
       foreign key (created_by) 
       references users (id);

    alter table on_demand_requests 
       add constraint FK424ftsybyoldrswj50nmojtog 
       foreign key (processed_by) 
       references users (id);

    alter table on_demand_requests 
       add constraint FK45dw5lju2ep3hakx5oxxurwxk 
       foreign key (server_id) 
       references servers (id);

    alter table on_demand_requests 
       add constraint FKlmqvb9wmmbp0uoxipwmd2l4fc 
       foreign key (user_id) 
       references users (id);

    alter table product_access_group_users 
       add constraint FKqoq9grad3t8gsvu1nhjub7hhb 
       foreign key (group_id) 
       references product_access_groups (id);

    alter table product_access_group_users 
       add constraint FK8jdnghc5rx0no1w2c4pwgk8e3 
       foreign key (user_id) 
       references users (id);

    alter table product_access_groups 
       add constraint FK26709hcuq7u1gf2pve1gimmpg 
       foreign key (product_id) 
       references products (id);

    alter table product_group_access_restrictions 
       add constraint FKn1ejywonrht8hikh5pwe4cvpa 
       foreign key (product_id) 
       references products (id);

    alter table product_group_access_restrictions 
       add constraint FKd9eqdfsg5fvamp7yy53kgjh17 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table products 
       add constraint FKog2rp4qthbtt2lfyhfo32lsw9 
       foreign key (category_id) 
       references categories (id);

    alter table products 
       add constraint FK6ykwv1yyi4wy9r98ctn3qe2mh 
       foreign key (created_by_id) 
       references users (id);

    alter table products 
       add constraint FKnncgn4kt2d3p28rcfomnw20tp 
       foreign key (updated_by_id) 
       references users (id);

    alter table quote_requests 
       add constraint FK4d7hruds1lu54kahiu8r22thc 
       foreign key (processed_by_id) 
       references users (id);

    alter table quote_requests 
       add constraint FK8c2ucjvohqhkhghgjqtcwmisc 
       foreign key (product_id) 
       references products (id);

    alter table quote_requests 
       add constraint FKe9s2opsb10njcmj4mrr156cmm 
       foreign key (user_id) 
       references users (id);

    alter table server_access 
       add constraint FK8rem7035sqhf9lt91jay6jxu1 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table server_group_access_restrictions 
       add constraint FKl9gbphc3rc1v0xd8susk8dxb8 
       foreign key (server_id) 
       references servers (id);

    alter table server_group_access_restrictions 
       add constraint FKrof6ijul4337r7e0wacls169h 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table servers 
       add constraint FKiolk7yohlihr08r8pusihqn58 
       foreign key (added_by_id_user) 
       references users (id);

    alter table servers 
       add constraint FKiidebcf7j1bdsvi84t8ifee1u 
       foreign key (category_id) 
       references categories (id);

    alter table servers 
       add constraint FK3lcxqp4h9yhalg597vdojsbw 
       foreign key (updated_by_id_user) 
       references users (id);

    alter table shop_access 
       add constraint FKi0un71soxckdl6ir3gmfkm088 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table subscriptions 
       add constraint FKtace5mflw3nuqke2xj2djhlio 
       foreign key (purchaser_id_user) 
       references users (id);

    alter table subscriptions 
       add constraint FK7n10brd53l3ni8b7hub58l5w9 
       foreign key (related_code_id) 
       references code (id);

    alter table user_balances 
       add constraint FKfw60yn584dehknpjjufbl72uo 
       foreign key (user_id) 
       references users (id);

    alter table user_group_assignments 
       add constraint FKqvi94pmfllux90l0wjam20hmr 
       foreign key (assigned_by_id) 
       references users (id);

    alter table user_group_assignments 
       add constraint FK47nb5ky8aem93pt9ss2uqa9e0 
       foreign key (user_id) 
       references users (id);

    alter table user_group_assignments 
       add constraint FKcxlnxa70nna47n4gff1ou271w 
       foreign key (user_group_id) 
       references user_groups (id);

    alter table user_groups 
       add constraint FK9e6806hxpv2syh6j1fe49hj1p 
       foreign key (created_by_id) 
       references users (id);

    alter table user_groups 
       add constraint FK4ua77krd7yunj41ukikwf2nuh 
       foreign key (updated_by_id) 
       references users (id);

    alter table user_prices 
       add constraint FKo4kbw0c2fdbt0mpehlnefqmxj 
       foreign key (created_by_id) 
       references users (id);

    alter table user_prices 
       add constraint FKjlovadcm19eyf1w95kf2466bl 
       foreign key (server_id) 
       references servers (id);

    alter table user_prices 
       add constraint FKtpjr6bl1r4wepkcaqmt9pso6w 
       foreign key (updated_by_id) 
       references users (id);

    alter table user_prices 
       add constraint FK9ifrf81cjbyg4rmvwv9u0d6e3 
       foreign key (user_id) 
       references users (id);

    alter table user_server_discounts 
       add constraint FKa4l0ws7y2byholikcmoicm2ul 
       foreign key (created_by_id) 
       references users (id);

    alter table user_server_discounts 
       add constraint FK4fj0vajbqxl8yse8ndya6mle6 
       foreign key (server_id) 
       references servers (id);

    alter table user_server_discounts 
       add constraint FKl27avwc1c9ccaule1w076eent 
       foreign key (updated_by_id) 
       references users (id);

    alter table user_server_discounts 
       add constraint FKk6hy9wl2xglhg105wk45ir78u 
       foreign key (user_id) 
       references users (id);
