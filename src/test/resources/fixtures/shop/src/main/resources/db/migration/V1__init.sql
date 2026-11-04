create table customer (id bigint primary key, email varchar(255) unique);
create table orders (id bigint primary key, customer_id bigint references customer(id), total_amount numeric not null, status varchar(32));
