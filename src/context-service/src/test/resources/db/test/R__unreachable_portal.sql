-- The tests never use the network: each one points the datasets to its own simulated portal.
UPDATE dataset SET url = 'http://localhost:1/' || id;
