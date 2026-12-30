INSERT INTO roles (
    role_name,
    description,
    system_role,
    active
) VALUES
    (
        'ADMIN',
        'Full access to users, configuration, operations, and reports.',
        TRUE,
        TRUE
    ),
    (
        'MANAGER',
        'Manages catalogue, inventory, suppliers, purchases, customers, and reports.',
        TRUE,
        TRUE
    ),
    (
        'STAFF',
        'Uses POS and permitted customer, product, stock, and sales functions.',
        TRUE,
        TRUE
    );

INSERT INTO categories (
    store_id,
    category_code,
    category_name,
    description,
    display_order,
    active
)
SELECT
    id,
    'GENERAL',
    'General',
    'Default category for products not yet classified.',
    0,
    TRUE
FROM store_settings
WHERE store_code = 'MAIN';

