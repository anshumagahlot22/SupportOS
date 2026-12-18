-- Demo data for local runs. The customer id is a fixed demo id; admins can create
-- orders for real customers with POST /api/tools/orders.
INSERT INTO orders (id, order_number, customer_id, item_summary, amount_paise, currency, status, placed_at) VALUES
    ('7b0f3c1e-2a4d-4e8f-9c61-0d5a1b2c3d01', 'ORD-1001', '00000000-0000-0000-0000-00000000c001',
     'Wireless earbuds', 349900, 'INR', 'DELIVERED', now() - interval '6 days'),
    ('7b0f3c1e-2a4d-4e8f-9c61-0d5a1b2c3d02', 'ORD-1002', '00000000-0000-0000-0000-00000000c001',
     'Running shoes', 459900, 'INR', 'SHIPPED', now() - interval '2 days'),
    ('7b0f3c1e-2a4d-4e8f-9c61-0d5a1b2c3d03', 'ORD-1003', '00000000-0000-0000-0000-00000000c001',
     'Laptop stand', 189900, 'INR', 'PLACED', now() - interval '3 hours');
